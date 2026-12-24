package com.mjreader;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.view.*;
import android.widget.*;
import org.json.*;
import javax.net.ssl.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** A local HTTPS OPDS server tests failover and actual downloads without public book payloads. */
final class CatalogCheck {
    private final Instrumentation test;
    private final Context context;
    private final java.util.concurrent.atomic.AtomicInteger brokenTransfers = new java.util.concurrent.atomic.AtomicInteger();
    private boolean pagingRetryObserved;
    private final java.util.concurrent.atomic.AtomicBoolean failNextPage = new java.util.concurrent.atomic.AtomicBoolean(true);
    private final Map<String, List<String>> rangeRequests = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger slowCatalog = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger transientRequests = new java.util.concurrent.atomic.AtomicInteger();
    private final CountDownLatch authorSearchStarted = new CountDownLatch(1);
    private final CountDownLatch releaseCover = new CountDownLatch(1);
    private final java.util.concurrent.atomic.AtomicBoolean simultaneousSearch = new java.util.concurrent.atomic.AtomicBoolean();
    CatalogCheck(Instrumentation test) { this.test = test; context = test.getTargetContext(); }
    private SearchCheck search;
    void run(boolean live) throws Exception { run(live, null); }
    void run(boolean live, String searchMode) throws Exception {
        if (searchMode != null) search = new SearchCheck(test);
        Notification notification = BookDownloadService.notification(context, "Orbit", 250_000, 1_000_000, 50_000);
        String details = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString();
        require("Orbit".contentEquals(notification.extras.getCharSequence(Notification.EXTRA_TITLE))
                && details.contains("25%") && details.contains("≈ 15") && notification.contentIntent != null
                && Notification.CATEGORY_PROGRESS.equals(notification.category) && !notification.extras.getBoolean(Notification.EXTRA_SHOW_WHEN),
                "Download notification shows the book, actual progress, estimated time and navigation");
        if (android.os.Build.VERSION.SDK_INT >= 36) {
            require(Notification.Builder.recoverBuilder(context, notification).getStyle() instanceof Notification.ProgressStyle progress
                    && progress.getProgress() == 25 && progress.getProgressTrackerIcon() != null && !progress.isProgressIndeterminate(),
                    "Android 16 download notification uses the native progress style");
            Notification preparing = BookDownloadService.notification(context, null, 0, -1, 0);
            require(Notification.Builder.recoverBuilder(context, preparing).getStyle() instanceof Notification.ProgressStyle progress
                    && progress.isProgressIndeterminate(), "Unknown download size leaves native progress indeterminate");
            for (boolean light : new boolean[]{true, false}) {
                var configuration = new android.content.res.Configuration(context.getResources().getConfiguration());
                configuration.uiMode = light ? android.content.res.Configuration.UI_MODE_NIGHT_NO
                        : android.content.res.Configuration.UI_MODE_NIGHT_YES;
                Context themed = context.createConfigurationContext(configuration);
                Notification transfer = BookDownloadService.notification(themed, "Orbit", 250, 1000, 0);
                require(Notification.Builder.recoverBuilder(themed, transfer).getStyle() instanceof Notification.ProgressStyle progress
                        && progress.getProgressSegments().get(0).getColor() == ReaderOptions.brand(light),
                        "Download progress uses the family accent for the system appearance");
            }
        }
        String before = context.getSharedPreferences("reader", 0).getString("options", "{}"), catalogBefore = context.getSharedPreferences("reader", 0).getString("catalog", "auto");
        byte[] epub = epub(); String original = "Привет из каталога. Hello from the catalog. " + System.currentTimeMillis();
        byte[] slow = (original + "\n" + "Тестовая книга. Original story.\n".repeat(16000)).getBytes(StandardCharsets.UTF_8);
        SSLSocketFactory oldFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream input = test.getContext().getAssets().open("catalog-test.p12")) { keys.load(input, "test-only".toCharArray()); }
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); km.init(keys, "test-only".toCharArray());
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); tm.init(keys);
        SSLContext ssl = SSLContext.getInstance("TLS"); ssl.init(km.getKeyManagers(), tm.getTrustManagers(), null);
        HttpsURLConnection.setDefaultSSLSocketFactory(ssl.getSocketFactory());
        SSLServerSocket server = (SSLServerSocket) ssl.getServerSocketFactory().createServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1"));
        String origin = "https://localhost:" + server.getLocalPort();
        ExecutorService requests = Executors.newCachedThreadPool(); List<String> imported = new ArrayList<>(), jobs = new ArrayList<>();
        requests.execute(() -> {
            while (!server.isClosed()) try {
                SSLSocket socket = (SSLSocket) server.accept(); requests.execute(() -> serve(socket, origin, epub, slow));
            } catch (IOException ignored) { }
        });
        try {
            if (search != null) {
                search.run(origin, searchMode.equals("manual"), imported, jobs);
                return;
            }
            coverLoadingCheck(origin);
            require(Flibusta.catalog("https://example.test/").equals("https://example.test/opds"), "Bare mirror domain normalized");
            try { Flibusta.catalog("https://example.test/wrong"); throw new AssertionError("Unsupported catalog path accepted"); } catch (IOException expected) { }
            var mirrorPrefs = context.getSharedPreferences("qa-mirrors", 0);
            mirrorPrefs.edit().putString("catalog.mirrors", origin + "/good/opds\nhttp://invalid.test/opds\n" + origin + "/good/opds")
                    .putString("catalog.last", origin + "/good/opds").commit();
            require(Flibusta.mirrors(mirrorPrefs).size() == Flibusta.MIRRORS.size() + 1 && Flibusta.mirrors(mirrorPrefs).get(0).equals(origin + "/good/opds"), "Validated mirror list deduplication and preference");
            mirrorPrefs.edit().clear().commit();
            var failover = Flibusta.loadMirrors(origin + "/bad/opds/search?searchTerm=test", Arrays.asList(origin + "/bad/opds", origin + "/good/opds"));
            require(failover.base().endsWith("/good/opds") && failover.feed().entries().size() == 2, "Automatic mirror failover");
            String searchBase = origin + "/good/opds";
            var authorMatch = Flibusta.loadSearch(Flibusta.searchUrl(searchBase, "author fixture", false), List.of(searchBase), null);
            require(simultaneousSearch.get() && authorMatch.url().contains("searchType=authors")
                    && authorMatch.feed().entries().get(0).title().equals("Matched author")
                    && !authorMatch.feed().entries().get(0).book(), "Search authors in parallel and show a match when no title matches");
            var titleMatch = Flibusta.loadSearch(Flibusta.searchUrl(searchBase, "title fixture", false), List.of(searchBase), null);
            require(titleMatch.url().contains("searchType=books") && titleMatch.feed().entries().get(0).book(),
                    "A matching title keeps the book results and their pagination");
            var retried = Flibusta.loadMirrors(origin + "/flaky/opds", Collections.singletonList(origin + "/flaky/opds"));
            require(transientRequests.get() == 3 && !retried.feed().entries().isEmpty(), "Bounded HTTP 503 retries");
            long started = android.os.SystemClock.elapsedRealtime();
            var fast = Flibusta.loadMirrors(origin + "/stall/opds/search?searchTerm=hedge", List.of(origin + "/stall/opds", origin + "/good/opds"));
            require(fast.base().endsWith("/good/opds") && android.os.SystemClock.elapsedRealtime() - started < 3500, "Slow mirror must not delay healthy fallback");
            var executor = Executors.newSingleThreadExecutor();
            try {
                Future<?> cancelled = executor.submit(() -> { try { Flibusta.loadMirrors(origin + "/stall/opds", List.of(origin + "/stall/opds")); } catch (Exception ignored) { } });
                Thread.sleep(200); cancelled.cancel(true);
                require(executor.submit(() -> true).get(2, TimeUnit.SECONDS), "Cancelled catalog request releases its worker");
            } finally { executor.shutdownNow(); }
            require(Flibusta.bookUrls("https://unrelated.test/book.epub", Flibusta.MIRRORS).size() == 1, "Never remap unrelated book hosts");
            require(Flibusta.bookUrls("https://flibusta.is/b/436421/fb2/opds",
                    List.of("https://flibusta.site/opds", "https://unrelated.test/opds")).equals(
                    List.of("https://flibusta.is/b/436421/fb2/opds", "https://flibusta.site/b/436421/fb2/opds")),
                    "Only known Flibusta mirrors share Flibusta book paths");
            require(Flibusta.preferFb2(new Flibusta.Acquisition("https://flibusta.is/b/436421/fb2/opds", "fb2"))
                    && !Flibusta.preferFb2(new Flibusta.Acquisition(origin + "/b/436421/fb2/opds", "fb2")),
                    "Prefer ready FB2 downloads at Flibusta");
            var redirected = Flibusta.load(origin + "/redirect/opds");
            require(redirected.entries().get(0).url().equals(origin + "/redirected/opds/local.txt")
                    && redirected.next().equals(origin + "/redirected/opds/search?page=2"), "Resolve feed links from the final URL");
            var first = failover.feed().entries().get(0);
            require(first.book() && first.format().equals("epub") && first.author().equals("MJReader"), "OPDS EPUB preference and author");
            require(first.cover().equals(origin + "/catalog-cover.png"), "OPDS thumbnails take precedence over full-size covers");
            require(first.alternatives().equals(List.of(new Flibusta.Acquisition(origin + "/not-used.fb2", "fb2"))),
                    "Keep the advertised FB2 alongside EPUB");
            Flibusta.Entry fb2Entry = null;
            for (String mime : new String[]{"application/fb2+zip", "application/x-fictionbook+xml", "application/fb2+xml", "application/x-fictionbook"}) {
                String feed = "<feed xmlns='http://www.w3.org/2005/Atom'><entry><title>FB2 from catalog</title>"
                        + "<link rel='http://opds-spec.org/acquisition' type='application/epub+zip' href='http://other.test/insecure.epub'/>"
                        + "<link rel='http://opds-spec.org/acquisition' type='text/plain' href='/unused.txt'/>"
                        + "<link rel='http://opds-spec.org/acquisition' type='" + mime + "' href='/book.fb2'/></entry></feed>";
                fb2Entry = Flibusta.parse(feed.getBytes(StandardCharsets.UTF_8), origin).entries().get(0);
                require(fb2Entry.format().equals("fb2") && fb2Entry.url().equals(origin + "/book.fb2"), "FB2 acquisition before TXT");
            }

            require(failover.feed().next().contains("page=2"), "Next-page URL");
            require(first.details().downloads() == 1234 && first.details().language().equals("ru") && first.details().size().equals("564 Kb"), "Catalog download metadata");
            require(first.details().publisher().equals("MJReader Originals") && first.details().issued().equals("2026")
                    && first.details().identifier().equals("urn:mjreader:orbit") && first.details().genres().equals(List.of("Научная фантастика")), "Publication metadata");
            require(first.description().contains("Original bilingual test story.") && !first.description().contains("Скачиваний:"), "Description separated from metadata");
            String xhtml = "<feed xmlns='http://www.w3.org/2005/Atom'><entry><title>Original</title><published>2026-11-09</published>"
                    + "<content type='xhtml'><div xmlns='http://www.w3.org/1999/xhtml'><p>Original story.</p><p>Language: en</p><p>Downloads: 1&#160;234</p></div></content>"
                    + "<link rel='http://opds-spec.org/acquisition' type='text/plain' href='/story.txt'/></entry></feed>";
            var xhtmlBook = Flibusta.parse(xhtml.getBytes(StandardCharsets.UTF_8), origin).entries().get(0);
            require(xhtmlBook.details().downloads() == 1234 && xhtmlBook.details().language().equals("en") && xhtmlBook.description().equals("Original story."), "XHTML paragraph metadata");
            require(xhtmlBook.details().issued().isEmpty(), "Catalog timestamp is not an edition date");
            var sorted = new ArrayList<>(failover.feed().entries());
            require(Flibusta.sortByDownloads(sorted) && sorted.get(0).details().downloads() == 2500, "Most downloaded first");
            var unknown = new Flibusta.Entry("Unknown", "", "", "https://example.test/unknown", "epub", true);
            sorted.add(unknown); Flibusta.sortByDownloads(sorted); require(sorted.get(sorted.size() - 1) == unknown, "Unknown counts sort last");
            String invalid = feed(origin, false).replace("1 234", "999999999999999999999999999999").replace("Скачиваний: 2500", "Скачиваний: -4");
            var missing = new ArrayList<>(Flibusta.parse(invalid.getBytes(StandardCharsets.UTF_8), origin).entries());
            require(missing.stream().allMatch(e -> e.details().downloads() == -1) && !Flibusta.sortByDownloads(missing), "Invalid counters preserve catalog order");
            var navigation = new ArrayList<>(sorted); navigation.add(new Flibusta.Entry("Section", "", "", origin + "/opds", "", false));
            var beforeSort = List.copyOf(navigation); require(!Flibusta.sortByDownloads(navigation) && beforeSort.equals(navigation), "Navigation order preserved");
            try { Flibusta.parse("<html>Blocked</html>".getBytes(StandardCharsets.UTF_8), origin); throw new AssertionError("HTML accepted as OPDS"); } catch (IOException expected) { }
            try { Flibusta.https("http://example.test/book.epub"); throw new AssertionError("Cleartext accepted"); } catch (IOException expected) { }
            String xxe = "<!DOCTYPE feed [<!ENTITY x SYSTEM 'file:///data/local/tmp/secret'>]><feed xmlns='http://www.w3.org/2005/Atom'><title>&x;</title></feed>";
            try { Flibusta.parse(xxe.getBytes(StandardCharsets.UTF_8), origin); throw new AssertionError("DTD entities accepted"); } catch (IOException expected) { }
            context.getSharedPreferences("reader", 0).edit().putString("catalog", origin + "/good/opds").commit();
            // Search the selected work in multiple languages using deterministic metadata.
            var titleCacheField = OpenLibrary.class.getDeclaredField("editionTitles");
            titleCacheField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, List<OpenLibrary.EditionTitle>> titleCache =
                    (Map<String, List<OpenLibrary.EditionTitle>>) titleCacheField.get(null);
            var translations = OpenLibrary.parseEditionTitles(new JSONObject("""
                    {"entries":[
                      {"title":"The Goldfinch","languages":[{"key":"/languages/eng"}]},
                      {"title":"Щегол","languages":[{"key":"/languages/rus"}]},
                      {"title":"El jilguero","languages":[{"key":"/languages/spa"}]}
                    ]}
                    """));
            synchronized (titleCache) { titleCache.put("OL16809803W", translations); }
            Intent discoveryIntent = new Intent(context, CatalogActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    .putExtra(CatalogActivity.EXTRA_DISCOVERY, true);
            var prefs = context.getSharedPreferences("reader", 0);
            boolean asked = prefs.getBoolean("catalog.notificationsRequested", false);
            prefs.edit().putBoolean("catalog.notificationsRequested", true).commit();
            CatalogActivity bridge = (CatalogActivity) test.startActivitySync(discoveryIntent);
            try {
                test.runOnMainSync(() -> {
                    try {
                        invoke(bridge, "selectWork", new Class[]{OpenLibrary.Work.class},
                                new OpenLibrary.Work("OL16809803W", "The Goldfinch", "Donna Tartt", 2013, 0));
                        invoke(bridge, "chooseEdition", new Class[]{});
                    } catch (RuntimeException error) { throw new AssertionError(error); }
                });
                var session = (CatalogSearch) field(bridge, "search");
                long end = System.currentTimeMillis() + 15000;
                while (session.files.busy() && System.currentTimeMillis() < end) Thread.sleep(50);
                test.waitForIdleSync();
                require(session.editions.size() == 2 && session.editions.stream().anyMatch(e -> e.entry.title().equals("El jilguero")),
                        "Card search merges translations and rejects the same title by another author");
                Flibusta.Entry match = session.editions.stream().filter(e -> e.entry.title().equals("Щегол")).findFirst().orElseThrow().entry;
                Flibusta.Entry choice = CatalogActivity.editionFormats(match, "txt").get(0);
                View[] stage = {null};
                test.runOnMainSync(() -> {
                    Button all = (Button) uncheckedField(bridge, "secondTab");
                    all.performClick();
                });
                test.waitForIdleSync();
                test.runOnMainSync(() -> {
                    View root = (View) uncheckedField(bridge, "root");
                    Button action = root.findViewWithTag("file:" + choice.url());
                    require(action != null && action.performClick() && uncheckedField(bridge, "root") == root
                                    && !(boolean) uncheckedField(bridge, "downloads"),
                            "Queuing the selected edition leaves the results visible");
                });
                test.waitForIdleSync();
                test.runOnMainSync(() -> {
                    View root = (View) uncheckedField(bridge, "root");
                    Button action = root.findViewWithTag("jobs");
                    require(action != null && action.performClick() && (boolean) uncheckedField(bridge, "downloads"),
                            "Selected edition opens Downloads using its own action");
                    stage[0] = (View) uncheckedField(bridge, "root");
                    require(bridge.getWindow().getDecorView().findViewWithTag(ReaderNavigation.TAG) != null,
                            "Transition from OPDS edition keeps the Downloads dock");
                });
                String id = waitJob(choice.url()); jobs.add(id);
                JSONObject done = waitState(id, "complete", 15000); imported.add(done.getString("book"));
                require(new Books(context).list().stream().anyMatch(book -> book.id().equals(done.optString("book"))
                        && book.text().equals("Original Russian search fixture. Книжный тест.")),
                        "Exactly the selected Russian edition is downloaded and imported");
                test.runOnMainSync(() -> require(uncheckedField(bridge, "root") == stage[0],
                        "First download snapshot and transfer completion keep the animated shell"));
            } finally {
                synchronized (titleCache) { titleCache.remove("OL16809803W"); }
                test.runOnMainSync(bridge::finish);
                prefs.edit().putBoolean("catalog.notificationsRequested", asked).commit();
            }
            for (int theme : new int[]{0, 2}) {
                context.getSharedPreferences("reader", 0).edit().putString("options", "{\"theme\":" + theme + "}").commit();
                CatalogActivity screen = (CatalogActivity) test.startActivitySync(new Intent(context, CatalogActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                test.waitForIdleSync(); capture("catalog-home-" + theme);
                EditText input = (EditText) field(screen, "input");
                test.runOnMainSync(() -> { input.requestFocus(); input.requestRectangleOnScreen(new android.graphics.Rect(0, 0, input.getWidth(), input.getHeight()), true);
                    ((android.view.inputmethod.InputMethodManager) screen.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT); });
                long keyboardUntil = System.currentTimeMillis() + 5000;
                boolean[] keyboardVisible = {false};
                do {
                    test.runOnMainSync(() -> {
                        WindowInsets insets = screen.getWindow().getDecorView().getRootWindowInsets();
                        keyboardVisible[0] = insets != null && insets.isVisible(WindowInsets.Type.ime());
                    });
                    if (!keyboardVisible[0]) Thread.sleep(100);
                } while (!keyboardVisible[0] && System.currentTimeMillis() < keyboardUntil);
                capture("catalog-keyboard-" + theme);
                require(keyboardVisible[0], "Catalog search keyboard");
                CountDownLatch releaseSearch = new CountDownLatch(1);
                ((ExecutorService) field(screen, "worker")).execute(() -> {
                    try { releaseSearch.await(); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                });
                try {
                    test.runOnMainSync(() -> {
                        input.setText("Орбита");
                        input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
                    });
                    test.getUiAutomation().waitForIdle(300, 5000);
                    capture("catalog-loading-" + theme);
                    test.runOnMainSync(() -> {
                        View skeleton = screen.getWindow().getDecorView().findViewWithTag("catalog-loading-skeleton");
                        require(skeleton instanceof androidx.compose.ui.platform.ComposeView
                                && skeleton.isShown() && skeleton.getHeight() > 0,
                                "First OPDS load displays a Compose placeholder");
                        Button cancel = screen.getWindow().getDecorView().findViewWithTag("catalog-cancel-loading");
                        require(cancel != null && cancel.performClick(), "Initial load can still be cancelled");
                    });
                    awaitLoadingRemoved(screen);
                    test.runOnMainSync(() -> {
                        EditText retryInput = (EditText) uncheckedField(screen, "input");
                        require(retryInput != null && retryInput.getText().toString().equals("Орбита"),
                                "Cancelling retains the query");
                        retryInput.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
                    });
                } finally { releaseSearch.countDown(); }
                awaitUi(screen);
                require(((List<?>) field(screen, "entries")).size() >= 2, "UI search results");
                awaitLoadingRemoved(screen);
                Object listRoot = field(screen, "root");
                long pagesUntil = System.currentTimeMillis() + 8000;
                while (((List<?>) field(screen, "entries")).size() < 3 && System.currentTimeMillis() < pagesUntil) {
                    ListView list = (ListView) field(screen, "resultsList");
                    test.runOnMainSync(() -> {
                        if ((boolean) uncheckedField(screen, "pagingFailed")) {
                            Button retry = (Button) uncheckedField(screen, "pagingRetry");
                            require(retry.getVisibility() == View.VISIBLE && retry.performClick(), "Retry a failed next page");
                            pagingRetryObserved = true;
                        } else list.smoothScrollBy(700, 200);
                    });
                    Thread.sleep(300);
                }
                require(pagingRetryObserved, "Pagination failure exposes a Retry action");
                require(((List<?>) field(screen, "entries")).size() == 3 && field(screen, "root") == listRoot, "Infinite paging appends without rebuilding screen");
                require(((Flibusta.Entry) ((List<?>) field(screen, "entries")).get(0)).details().downloads() == 5000, "New pages participate in download sorting");
                test.runOnMainSync(() -> ((ListView) uncheckedField(screen, "resultsList")).setSelection(0)); test.waitForIdleSync();
                boolean[] coverVisible = {false};
                for (int attempt = 0; attempt < 50 && !coverVisible[0]; attempt++) {
                    test.runOnMainSync(() -> {
                        FrameLayout artwork = screen.getWindow().getDecorView().findViewWithTag("catalog-cover");
                        coverVisible[0] = artwork != null && hasCover(artwork);
                    });
                    if (!coverVisible[0]) Thread.sleep(100);
                }
                require(coverVisible[0], "Search paints the advertised OPDS cover");
                capture("catalog-results-" + theme);
                test.runOnMainSync(() -> invoke(screen, "bookDetails", new Class[]{Flibusta.Entry.class}, first)); test.waitForIdleSync(); capture("catalog-book-" + theme);
                test.getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
                for (int i = 0; i < 100 && field(screen, "resultsList") == null; i++) Thread.sleep(40);
                test.waitForIdleSync();
                require(field(screen, "resultsList") != null && ((List<?>) field(screen, "entries")).size() == 3,
                        "System Back from the book retains all catalog pages");
                if (theme == 0) {
                    int index = ((List<?>) field(screen, "entries")).indexOf(first);
                    test.runOnMainSync(() -> ((ListView) uncheckedField(screen, "resultsList")).setSelectionFromTop(index + 1, 0)); test.waitForIdleSync();
                    test.runOnMainSync(() -> {
                        View cardDetails = screen.getWindow().getDecorView().findViewWithTag("details:" + first.url());
                        require(cardDetails != null && cardDetails.performClick(), "Browse row opens book details");
                    });
                    test.waitForIdleSync();
                    test.runOnMainSync(() -> {
                        View choose = screen.getWindow().getDecorView().findViewWithTag("choose-edition");
                        require(choose != null && choose.performClick(), "Choose edition before any download");
                        ((Button) uncheckedField(screen, "secondTab")).performClick();
                    });
                    test.waitForIdleSync();
                    capture("catalog-direct-download");
                    require(BookDownloads.list(context).stream().noneMatch(item -> first.url().equals(item.optString("url"))),
                            "Opening a catalog entry or its editions must not start the transfer");
                    CountDownLatch releaseCatalogWorker = new CountDownLatch(1);
                    ((ExecutorService) field(screen, "worker")).execute(() -> {
                        try { releaseCatalogWorker.await(); }
                        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    });
                    JSONObject complete;
                    try {
                        test.runOnMainSync(() -> {
                            View stageRoot = (View) uncheckedField(screen, "root");
                            Button button = stageRoot.findViewWithTag("file:" + first.url());
                            require(button != null && button.getContentDescription().toString().contains("EPUB") && button.performClick(),
                                    "Queue the explicitly selected file from the edition");
                            require(!(boolean) uncheckedField(screen, "downloads") && uncheckedField(screen, "root") == stageRoot,
                                    "Queueing a book must leave results on screen");
                            BaseAdapter rows = (BaseAdapter) uncheckedField(screen, "searchRows");
                            boolean shortcut = false;
                            for (int i = 0; i < rows.getCount(); i++) {
                                Button action = rows.getView(i, null, null).findViewWithTag("jobs");
                                if (action != null && action.getText().length() > 0) shortcut = true;
                            }
                            require(shortcut, "Queued book offers a labelled shortcut to Downloads");
                            screen.finish();
                        });
                        String id = waitJob(first.url()); jobs.add(id);
                        complete = waitState(id, "complete", 20000);
                        require(!context.getSharedPreferences("reader", 0).getBoolean("catalog.notificationsRequested", false),
                                "Closing the catalog immediately never opens a notification permission prompt");
                    } finally { releaseCatalogWorker.countDown(); }
                    String interruptedUrl = origin + "/restore.txt";
                    String orphan = BookDownloads.create(context, new Flibusta.Entry("Interrupted", "", "", interruptedUrl, "txt", true));
                    jobs.add(orphan);
                    byte[] prefix = "First".getBytes(StandardCharsets.UTF_8);
                    Files.write(new File(BookDownloads.dir(context, orphan), "book.part").toPath(), prefix);
                    BookDownloads.save(context, BookDownloads.get(context, orphan).put("state", "downloading")
                            .put("partialUrl", interruptedUrl).put("partialETag", "\"book-v1\"")
                            .put("partialTotal", "First edition restore.".length()));
                    CatalogActivity taskScreen = (CatalogActivity) test.startActivitySync(new Intent(context, CatalogActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                            .putExtra(CatalogActivity.EXTRA_DOWNLOADS, true));
                    JSONObject restoredTransfer = waitState(orphan, "complete", 20000);
                    imported.add(restoredTransfer.getString("book"));
                    require(List.of("bytes=5-/\"book-v1\"").equals(rangeRequests.get("/restore.txt"))
                            && new Books(context).list().stream().anyMatch(b -> b.id().equals(restoredTransfer.optString("book"))
                            && b.text().equals("First edition restore.")), "Opening Downloads recovers a validated partial after process loss");
                    String bookId = complete.getString("book"); imported.add(bookId);
                    Books.Book book = new Books(context).list().stream().filter(b -> b.id().equals(bookId)).findFirst().orElseThrow();
                    require(book.title().equals("Орбита из каталога") && book.chapters().size() == 2 && book.cover() != null, "EPUB title, cover and chapters imported");
                    var broken = new Flibusta.Entry("Broken transfer", "", "", origin + "/broken.txt", "txt", true);
                    String brokenId = BookDownloads.create(context, broken); jobs.add(brokenId);
                    test.runOnMainSync(() -> BookDownloadService.command(context, "start", brokenId));
                    JSONObject recovered = waitState(brokenId, "complete", 20000); imported.add(recovered.getString("book"));
                    require(brokenTransfers.get() == 2 && new Books(context).list().stream().anyMatch(b -> b.id().equals(recovered.optString("book"))
                            && b.text().equals("The lighthouse transfer recovered.")), "Truncated transfer retries from zero without duplicated bytes");
                    for (String mode : List.of("resume", "replace", "invalid")) {
                        var entry = new Flibusta.Entry(mode, "", "", origin + "/" + mode + ".txt", "txt", true);
                        String id = BookDownloads.create(context, entry); jobs.add(id);
                        test.runOnMainSync(() -> BookDownloadService.command(context, "start", id));
                        JSONObject result = waitState(id, "complete", 20000);
                        imported.add(result.getString("book"));
                        String expected = (mode.equals("replace") ? "Fresh" : "First") + " edition " + mode + ".";
                        require(new Books(context).list().stream().anyMatch(b -> b.id().equals(result.optString("book"))
                                && b.text().equals(expected)), "No mixed editions or skipped bytes after " + mode);
                        List<String> seen = rangeRequests.get("/" + mode + ".txt");
                        List<String> expectedRequests = mode.equals("invalid") ? List.of("", "bytes=5-/\"book-v1\"", "") : List.of("", "bytes=5-/\"book-v1\"");
                        require(expectedRequests.equals(seen), "Validated range requests for " + mode + ": " + seen);
                        require(!new File(BookDownloads.dir(context, id), "book.part").exists(), "Imported partial cleaned");
                    }
                    var fallback = new Flibusta.Entry("Format fallback", "", "", origin + "/invalid.epub", "epub", true,
                            List.of(new Flibusta.Acquisition(fb2Entry.url(), fb2Entry.format())));
                    String fb2Id = BookDownloads.create(context, new Flibusta.Entry(fallback.title(), "", "",
                            fallback.url(), fallback.format(), true)); jobs.add(fb2Id);
                    require(BookDownloads.create(context, fallback).equals(fb2Id), "Update a saved download without changing its ID");
                    test.runOnMainSync(() -> BookDownloadService.command(context, "start", fb2Id));
                    JSONObject fb2Complete = waitState(fb2Id, "complete", 20000); imported.add(fb2Complete.getString("book"));
                    require(fb2Complete.optString("downloadFormat").equals("fb2")
                            && new Books(context).list().stream().anyMatch(b -> b.id().equals(fb2Complete.optString("book"))
                            && b.title().equals("Маяк из FB2") && b.text().contains("Мира нашла сигнал.")),
                            "Invalid EPUB falls back to a persisted FB2 acquisition and imports the ZIP");
                    Thread.sleep(1300); capture("catalog-complete");
                    test.runOnMainSync(() -> {
                        View ready = taskScreen.getWindow().getDecorView();
                        require(ready.findViewWithTag("download-group-COMPLETE") != null
                                        && ready.findViewWithTag("download-status") != null && ready.findViewWithTag("download-progress") == null,
                                "Completed books have a separate group with no transfer meter");
                    });
                    var slowEntry = failover.feed().entries().get(1); String slowId = BookDownloads.create(context, slowEntry); jobs.add(slowId);
                    test.runOnMainSync(() -> BookDownloadService.command(context, "start", slowId));
                    long deadline = System.currentTimeMillis() + 10000;
                    while (BookDownloads.get(context, slowId).optLong("done") == 0 && System.currentTimeMillis() < deadline) Thread.sleep(100);
                    require(BookDownloads.get(context, slowId).optLong("done") > 0, "Stream progress persisted");
                    ListView downloadsList = (ListView) field(taskScreen, "downloadsList");
                    Button[] cancelTransfer = {null};
                    long progressUntil = System.currentTimeMillis() + 5000;
                    do {
                        test.runOnMainSync(() -> {
                            View screenView = taskScreen.getWindow().getDecorView();
                            android.widget.ProgressBar progress = screenView.findViewWithTag("download-progress");
                            if (progress == null || !progress.isShown() || progress.getProgress() <= 0) return;
                            require(downloadsList == uncheckedField(taskScreen, "downloadsList")
                                            && screenView.findViewWithTag("download-group-ACTIVE") != null,
                                    "Active transfers appear first while the list and its navigation stay mounted");
                            Button cancel = screenView.findViewWithTag("download-cancel");
                            require(cancel != null && cancel.getWidth() >= Math.round(48 * context.getResources().getDisplayMetrics().density)
                                            && cancel.getContentDescription() != null,
                                    "Active transfer has an accessible 48 dp cancel target");
                            cancelTransfer[0] = cancel;
                        });
                        if (cancelTransfer[0] == null) Thread.sleep(100);
                    } while (cancelTransfer[0] == null && System.currentTimeMillis() < progressUntil);
                    require(cancelTransfer[0] != null, "Visible transfer shows determinate progress");
                    capture("downloads-transfer");
                    test.runOnMainSync(() -> require(cancelTransfer[0].performClick(), "Cancel from the active transfer row"));
                    waitState(slowId, "cancelled", 10000);
                    test.runOnMainSync(() -> BookDownloadService.command(context, "start", slowId));
                    Instrumentation.ActivityMonitor readerMonitor = test.addMonitor(MainActivity.class.getName(), null, false);
                    test.runOnMainSync(() -> invoke(taskScreen, "readDownload", new Class[]{JSONObject.class}, complete));
                    MainActivity reader = (MainActivity) test.waitForMonitorWithTimeout(readerMonitor, 10000);
                    test.removeMonitor(readerMonitor);
                    require(reader != null, "Read opens MJReader from standalone Downloads");
                    try {
                        long readingDeadline = System.currentTimeMillis() + 10000;
                        while (field(reader, "reading") == null && System.currentTimeMillis() < readingDeadline) Thread.sleep(50);
                        require(field(reader, "reading") != null && field(reader, "current") instanceof Books.Book opened
                                && opened.id().equals(bookId), "Read opens the imported book with its saved ID");
                    } finally { test.runOnMainSync(reader::finish); }
                    JSONObject retry = waitState(slowId, "complete", 20000); imported.add(retry.getString("book"));
                    require(new Books(context).list().stream().anyMatch(b -> b.text().contains(original)), "Background retry and full text import");
                } else {
                    Instrumentation.ActivityMonitor monitor = test.addMonitor(CatalogActivity.class.getName(), null, false); test.runOnMainSync(screen::recreate);
                    CatalogActivity restored = (CatalogActivity) test.waitForMonitorWithTimeout(monitor, 5000); test.removeMonitor(monitor); require(restored != null, "Screen recreated"); awaitUi(restored);
                    try {
                        require(((List<?>) field(restored, "entries")).size() == 3, "All loaded pages retained after recreation");
                        test.runOnMainSync(() -> {
                            EditText query = (EditText) uncheckedField(restored, "input");
                            query.setText("x".repeat(201));
                            invoke(restored, "search", new Class[]{});
                            require(query.getError() != null && ((List<?>) uncheckedField(restored, "entries")).size() == 3,
                                    "Invalid query keeps results and can be corrected in place");
                            query.setText("Орбита");
                        });
                        checkMirrorFeedback(restored, origin + "/redirect/opds");
                        Flibusta.Entry tooLarge = new Flibusta.Entry("x".repeat(32001), "", "", origin + "/oversized.txt", "txt", true);
                        test.runOnMainSync(() -> {
                            invoke(restored, "chooseFile", new Class[]{EditionSearch.Edition.class, Flibusta.Acquisition.class},
                                    new EditionSearch.Edition(tooLarge), tooLarge.files().get(0));
                            ViewGroup error = restored.getWindow().getDecorView().findViewWithTag("catalog-action-error");
                            require(error.isShown() && error.getChildAt(0).getAccessibilityLiveRegion() == View.ACCESSIBILITY_LIVE_REGION_POLITE
                                    && error.getChildAt(error.getChildCount() - 1).performClick() && error.isShown()
                                    && ((List<?>) uncheckedField(restored, "entries")).size() == 3,
                                    "Queue failure must keep the results and an inline retry");
                        });
                        String failed = origin + "/good/opds/unavailable";
                        test.runOnMainSync(() -> invoke(restored, "load", new Class[]{String.class, boolean.class}, failed, false));
                        awaitUi(restored);
                        require(failed.equals(field(restored, "failedUrl")) && ((List<?>) field(restored, "entries")).size() == 3,
                                "Failed search retains previous results and its retry URL");
                        test.runOnMainSync(() -> invoke(restored, "selectSource", new Class[]{String.class}, origin + "/redirect/opds"));
                        require(field(restored, "failedUrl").equals("") && field(restored, "feedTitle").equals("")
                                        && ((List<?>) field(restored, "entries")).isEmpty()
                                        && ((EditText) field(restored, "input")).getText().toString().equals("Орбита"),
                                "Changing mirrors clears the previous feed and errors while preserving the search draft");
                    } finally { test.runOnMainSync(restored::finish); }
                }
            }
        } finally {
            for (String id : jobs) { context.stopService(new Intent(context, BookDownloadService.class)); if (!BookDownloadService.active(id)) BookDownloads.delete(BookDownloads.dir(context, id)); }
            for (String id : imported) Files.deleteIfExists(new File(context.getFilesDir(), "books/" + id + ".json").toPath());
            server.close(); requests.shutdownNow(); HttpsURLConnection.setDefaultSSLSocketFactory(oldFactory);
            context.getSharedPreferences("reader", 0).edit().putString("catalog", catalogBefore).putString("options", before).commit();
        }
        if (live) {
            var root = Flibusta.loadMirrors(Flibusta.DEFAULT, Flibusta.MIRRORS); require(!root.feed().entries().isEmpty(), "Live OPDS root");
            var authors = Flibusta.loadMirrors(Flibusta.searchUrl(root.base(), "Pushkin", true), Flibusta.mirrors(root.base()));
            require(authors.feed().entries().stream().anyMatch(e -> e.title().contains("Пушкин")), "Live author search");
            var books = Flibusta.loadMirrors(root.base() + "/new/0/new", Flibusta.mirrors(root.base()));
            require(books.feed().entries().stream().anyMatch(e -> e.format().equals("epub")), "Live book feed acquisition links");
        }
    }
    private void coverLoadingCheck(String origin) throws Exception {
        CatalogCovers covers = new CatalogCovers();
        ReaderOptions theme = new ReaderOptions("{}");
        FrameLayout[] previews = new FrameLayout[3];
        String address = origin + "/delayed-cover.png";
        try {
            test.runOnMainSync(() -> {
                previews[0] = covers.artwork(context, theme, address, new ReaderIcon(context, "book", theme.muted()));
                previews[1] = covers.artwork(context, theme, origin + "/missing-cover.png",
                        new ReaderIcon(context, "book", theme.muted()));
                previews[2] = covers.artwork(context, theme, "", new ReaderIcon(context, "book", theme.muted()));
                for (int index : new int[]{0, 1}) {
                    FrameLayout cover = previews[index];
                    require(cover.getChildCount() == 2 && cover.getChildAt(1) instanceof ReaderSkeleton
                            && cover.getChildAt(0).getVisibility() == View.INVISIBLE,
                            "An in-flight cover shows only its skeleton");
                }
                require(previews[2].getChildCount() == 1 && previews[2].getChildAt(0).getVisibility() == View.VISIBLE,
                        "A book with no advertised cover shows its fallback immediately");
            });
            releaseCover.countDown();
            boolean[] done = {false};
            for (int attempt = 0; attempt < 50 && !done[0]; attempt++) {
                test.runOnMainSync(() -> done[0] = hasCover(previews[0]) && previews[1].getChildCount() == 1
                        && previews[1].getChildAt(0).getVisibility() == View.VISIBLE);
                if (!done[0]) Thread.sleep(100);
            }
            require(done[0], "Successful and failed cover requests both remove the skeleton");
            test.runOnMainSync(() -> require(hasCover(covers.artwork(context, theme, address,
                    new ReaderIcon(context, "book", theme.muted()))), "Cached covers display immediately"));
        } finally {
            releaseCover.countDown();
            test.runOnMainSync(covers::close);
        }
    }

    private static boolean hasCover(FrameLayout preview) {
        return preview.getChildCount() == 1 && preview.getChildAt(0) instanceof ImageView image
                && image.getVisibility() == View.VISIBLE && image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable;
    }

    private void serve(SSLSocket socket, String origin, byte[] epub, byte[] slow) {
        try (socket) {
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII)); String line = reader.readLine();
            if (line == null) return;
            String path = line.split(" ")[1], range = "", validator = "";
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String header = line.substring(0, colon);
                if (header.equalsIgnoreCase("Range")) range = line.substring(colon + 1).trim();
                if (header.equalsIgnoreCase("If-Range")) validator = line.substring(colon + 1).trim();
            }
            if (search != null) {
                search.serve(socket.getOutputStream(), path, epub, fb2());
                return;
            }
            if (Set.of("/resume.txt", "/replace.txt", "/invalid.txt", "/restore.txt").contains(path)) {
                String mode = path.substring(1, path.length() - 4);
                List<String> requests = rangeRequests.computeIfAbsent(path, ignored -> new CopyOnWriteArrayList<>());
                requests.add(range.isEmpty() ? "" : range + "/" + validator);
                boolean first = requests.size() == 1 && !mode.equals("restore"), replace = mode.equals("replace") && !first;
                byte[] body = ((replace ? "Fresh" : "First") + " edition " + mode + ".").getBytes(StandardCharsets.UTF_8);
                boolean ranged = !range.isEmpty() && !replace;
                int offset = ranged ? 5 : 0;
                String rangeHeader = ranged ? "Content-Range: bytes " + (mode.equals("invalid") ? 4 : offset) + "-" + (body.length - 1) + "/" + body.length + "\r\n" : "";
                OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 " + (ranged ? "206 Partial Content" : "200 OK") + "\r\nContent-Type: text/plain\r\n"
                        + "ETag: " + (replace ? "\"book-v2\"" : "\"book-v1\"") + "\r\n" + rangeHeader
                        + "Content-Length: " + (body.length - offset) + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body, offset, first ? 5 : body.length - offset); out.flush(); return;
            }
            if (path.equals("/redirect/opds")) {
                socket.getOutputStream().write(("HTTP/1.1 302 Found\r\nLocation: /redirected/opds/search?query=original\r\n"
                        + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                return;
            }
            if (path.startsWith("/stall/")) { slowCatalog.incrementAndGet(); Thread.sleep(5000); }
            int status = path.startsWith("/bad/") || path.startsWith("/flaky/") && transientRequests.getAndIncrement() < 2 ? 503 : 200;
            if (path.equals("/good/opds/unavailable")) status = 404;
            if (path.contains("page=2") && path.startsWith("/good/") && failNextPage.getAndSet(false)) status = 404;
            byte[] data = path.equals("/broken.txt") ? "The lighthouse transfer recovered.".getBytes(StandardCharsets.UTF_8) : path.equals("/book.fb2") ? fb2() : path.equals("/book.epub") ? epub : path.equals("/slow.txt") ? slow : feed(origin, path.contains("page=2")).getBytes(StandardCharsets.UTF_8);
            if (path.startsWith("/good/opds/search?searchType=books&searchTerm=")) {
                String term = java.net.URLDecoder.decode(path.substring(path.indexOf("searchTerm=") + 11), StandardCharsets.UTF_8);
                if (term.equals("The Goldfinch")) data = editionFeed(term, "Another Writer", "en", "/unrelated.txt");
                if (term.equals("Щегол")) data = editionFeed(term, "Донна Тартт", "ru", "/goldfinch-fixture.txt");
                if (term.equals("El jilguero")) data = editionFeed(term, "Tartt, Donna", "es", "/jilguero-fixture.txt");
            }
            if (path.equals("/goldfinch-fixture.txt"))
                data = "Original Russian search fixture. Книжный тест.".getBytes(StandardCharsets.UTF_8);
            if (path.equals("/missing-cover.png")) status = 404;
            if (path.equals("/catalog-cover.png") || path.equals("/delayed-cover.png")) {
                if (path.equals("/delayed-cover.png")) releaseCover.await(4, TimeUnit.SECONDS);
                Bitmap poster = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888);
                poster.eraseColor(0xff805bc0);
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                poster.compress(Bitmap.CompressFormat.PNG, 100, png);
                poster.recycle();
                data = png.toByteArray();
            }
            if (path.endsWith("searchTerm=author+fixture")) {
                String body = "";
                if (path.contains("searchType=authors")) {
                    authorSearchStarted.countDown();
                    body = "<entry><title>Matched author</title><link type='application/atom+xml' href='/good/opds/author'/></entry>";
                } else simultaneousSearch.set(authorSearchStarted.await(3, TimeUnit.SECONDS));
                data = ("<feed xmlns='http://www.w3.org/2005/Atom'>" + body + "</feed>").getBytes(StandardCharsets.UTF_8);
            }
            if (path.startsWith("/redirected/opds/")) data = ("<feed xmlns='http://www.w3.org/2005/Atom'>"
                    + "<link rel='next' href='?page=2'/><entry><title>Redirected</title>"
                    + "<link rel='http://opds-spec.org/acquisition' type='text/plain' href='local.txt'/></entry></feed>").getBytes(StandardCharsets.UTF_8);
            String mime = path.endsWith(".png") ? "image/png" : path.endsWith("fb2") ? "application/fb2+zip"
                    : path.endsWith("epub") ? "application/epub+zip" : path.endsWith("txt") ? "text/plain" : "application/atom+xml";
            OutputStream output = socket.getOutputStream(); output.write(("HTTP/1.1 " + status + " Test\r\nContent-Type: " + mime + "\r\nContent-Length: " + data.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            if (path.equals("/broken.txt") && brokenTransfers.getAndIncrement() == 0) { output.write(data, 0, 5); output.flush(); return; }
            for (int pos = 0; pos < data.length; pos += 4096) { output.write(data, pos, Math.min(4096, data.length - pos)); output.flush(); if (path.equals("/slow.txt")) Thread.sleep(25); }
        } catch (Exception ignored) { }
    }
    private static byte[] editionFeed(String title, String author, String language, String url) {
        return ("<feed xmlns='http://www.w3.org/2005/Atom' xmlns:dc='http://purl.org/dc/terms/'>"
                + "<title>Edition fixture</title><entry><title>" + title + "</title><author><name>" + author
                + "</name></author><dc:language>" + language + "</dc:language>"
                + "<link rel='http://opds-spec.org/acquisition' type='text/plain' href='" + url + "'/>"
                + "</entry></feed>").getBytes(StandardCharsets.UTF_8);
    }

    private String feed(String origin, boolean second) {
        String result = "<feed xmlns='http://www.w3.org/2005/Atom' xmlns:dc='http://purl.org/dc/terms/'><title>Книги для нового путешествия</title><link rel='next' href='?page=2'/><entry><title>Орбита из каталога</title><author><name>MJReader</name></author><dc:language>ru</dc:language><dc:publisher>MJReader Originals</dc:publisher><dc:issued>2026</dc:issued><dc:identifier>urn:mjreader:orbit</dc:identifier><category term='sf' label='Научная фантастика'/><content type='html'>История о маяке на орбите. Original bilingual test story.&lt;br/&gt;Язык: ru&lt;br/&gt;Размер: 564 Kb&lt;br/&gt;Скачиваний: 1 234&lt;br/&gt;</content><link rel='http://opds-spec.org/acquisition/open-access' type='application/fb2+zip' href='/not-used.fb2'/><link rel='http://opds-spec.org/acquisition/open-access' type='application/epub+zip' href='" + origin + "/book.epub'/></entry><entry><title>Долгая история</title><author><name>MJReader</name></author><content>Скачиваний: 2500</content><link rel='http://opds-spec.org/acquisition/open-access' type='text/plain' href='" + origin + "/slow.txt'/></entry></feed>";
        if (second) result = result.replace("<link rel='next' href='?page=2'/>", "").replace("</feed>", "<entry><title>Новая история</title><author><name>MJReader</name></author><content>Скачиваний: 5000</content><link rel='http://opds-spec.org/acquisition/open-access' type='application/epub+zip' href='" + origin + "/book.epub?edition=2'/></entry></feed>");
        String artwork = "<link rel='http://opds-spec.org/image' type='image/jpeg' href='/full-cover.jpg'/>"
                + "<link rel='http://opds-spec.org/image/thumbnail' type='image/png' href='/catalog-cover.png'/>";
        return result.replace("</entry>", artwork + "</entry>");
    }
    private byte[] fb2() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("story.fb2"));
            zip.write(("<?xml version='1.0' encoding='UTF-8'?><FictionBook xmlns='http://www.gribuser.ru/xml/fictionbook/2.0'>"
                    + "<description><title-info><book-title>Маяк из FB2</book-title></title-info></description>"
                    + "<body><section><title><p>Сигнал</p></title><p>Мира нашла сигнал.</p></section></body></FictionBook>").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
    private byte[] epub() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            entry(zip, "META-INF/container.xml", "<container xmlns='urn:oasis:names:tc:opendocument:xmlns:container'><rootfiles><rootfile full-path='book.opf'/></rootfiles></container>");
            entry(zip, "book.opf", "<package xmlns='http://www.idpf.org/2007/opf'><metadata xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:title>Орбита из каталога</dc:title><dc:creator>MJReader</dc:creator></metadata><manifest><item id='a' href='a.xhtml'/><item id='b' href='b.xhtml'/><item id='cover' href='cover.png' properties='cover-image'/></manifest><spine><itemref idref='a'/><itemref idref='b'/></spine></package>");
            entry(zip, "a.xhtml", "<html><body><h1>Начало</h1><p>Собственная тестовая история. " + System.currentTimeMillis() + "</p></body></html>"); entry(zip, "b.xhtml", "<html><body><h1>Возвращение</h1><p>Original test story.</p></body></html>");
            Bitmap cover = Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888); cover.eraseColor(0xffabd960); zip.putNextEntry(new ZipEntry("cover.png")); cover.compress(Bitmap.CompressFormat.PNG, 100, zip); zip.closeEntry(); cover.recycle();
        }
        return bytes.toByteArray();
    }
    private void entry(ZipOutputStream zip, String name, String data) throws IOException { zip.putNextEntry(new ZipEntry(name)); zip.write(data.getBytes(StandardCharsets.UTF_8)); zip.closeEntry(); }
    private void checkMirrorFeedback(CatalogActivity screen, String url) throws Exception {
        var prefs = context.getSharedPreferences("reader", 0);
        String original = prefs.getString("catalog.mirrors", null);
        Object results = field(screen, "root");
        try {
            test.runOnMainSync(() -> invoke(screen, "addMirror", new Class[]{}));
            test.waitForIdleSync();
            test.runOnMainSync(() -> {
                View form = android.view.inspector.WindowInspector.getGlobalWindowViews().stream()
                        .filter(window -> window.findViewWithTag("mirror-address") != null).findFirst().orElseThrow();
                EditText address = form.findViewWithTag("mirror-address");
                Button check = form.findViewWithTag("mirror-check");
                address.setText("http://example.test");
                check.performClick();
                require(address.getError() != null && check.isEnabled(), "Invalid mirror can be corrected in place");
                address.setText(url);
                check.performClick();
            });
            boolean[] verified = {false};
            for (int i = 0; i < 100 && !verified[0]; i++) {
                test.runOnMainSync(() -> {
                    for (View window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                        TextView item = window.findViewWithTag("dialog-item-1");
                        if (item == null || !window.hasWindowFocus()) continue;
                        String label = item.getText().toString();
                        if (label.contains("/redirect") && (label.contains("Verified") || label.contains("Проверено"))) {
                            verified[0] = true;
                            window.findViewWithTag("dialog-close").performClick();
                        }
                    }
                });
                if (!verified[0]) Thread.sleep(50);
            }
            test.waitForIdleSync();
            require(verified[0] && Flibusta.mirrors(prefs).contains(url) && field(screen, "root") == results
                    && ((List<?>) field(screen, "entries")).size() == 3, "Verified mirror must leave results intact");
        } finally {
            prefs.edit().putString("catalog.mirrors", original).commit();
        }
    }
    private String waitJob(String url) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            for (JSONObject job : BookDownloads.list(context)) {
                if (url.equals(job.optString("url"))) return job.optString("id");
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Download not queued after closing catalog: " + url);
    }
    private JSONObject waitState(String id, String state, long timeout) throws Exception {
        long end = System.currentTimeMillis() + timeout; JSONObject job = null;
        while (System.currentTimeMillis() < end) { job = BookDownloads.get(context, id); if (job.optString("state").equals(state)) return job; if (job.optString("state").equals("error")) throw new AssertionError(job.toString()); Thread.sleep(100); }
        throw new AssertionError("Expected " + state + ": " + job);
    }
    private Object uncheckedField(Object object, String name) { try { return field(object, name); } catch (Exception error) { throw new RuntimeException(error); } }
    private Object field(Object object, String name) throws Exception { var field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(object); }
    private void invoke(Object object, String name, Class<?>[] types, Object... values) { try { var method = object.getClass().getDeclaredMethod(name, types); method.setAccessible(true); method.invoke(object, values); } catch (Exception error) { throw new RuntimeException(error); } }
    private void awaitLoadingRemoved(CatalogActivity activity) throws InterruptedException {
        boolean[] removed = {false};
        for (int attempt = 0; attempt < 100; attempt++) {
            test.runOnMainSync(() -> removed[0] = activity.getWindow().getDecorView()
                    .findViewWithTag("catalog-loading-skeleton") == null);
            if (removed[0]) return;
            Thread.sleep(30);
        }
        throw new AssertionError("The catalog placeholder remained after loading ended");
    }
    private void awaitUi(CatalogActivity activity) throws Exception { long end = System.currentTimeMillis() + 60000; while ((boolean) field(activity, "busy") && System.currentTimeMillis() < end) Thread.sleep(100); require(!(boolean) field(activity, "busy"), "UI completed"); test.waitForIdleSync(); }
    private void capture(String name) throws Exception { Thread.sleep(300); try (FileOutputStream out = new FileOutputStream(new File(context.getFilesDir(), "qa-" + name + ".png"))) { test.getUiAutomation().takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, out); } }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
