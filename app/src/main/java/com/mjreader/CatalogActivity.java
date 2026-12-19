package com.mjreader;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/** Flibusta's OPDS catalog and direct book downloads, using the reader's native controls. */
public class CatalogActivity extends Activity {
    static final String EXTRA_DOWNLOADS = "downloads", EXTRA_READ_BOOK = "readDownload", EXTRA_SETTINGS = "openSettings";
    static final String EXTRA_LIBRARY = "openLibrary", EXTRA_DISCOVERY = "discover";
    private boolean discovery, editions;
    private String discoveryQuery = "", submittedQuery = "", discoveryError = "", formatFilter = "", languageFilter = "";
    private OpenLibrary.Scope discoveryScope = OpenLibrary.Scope.ALL;
    private OpenLibrary.Topic topic = OpenLibrary.Topic.ADVENTURE;
    private List<OpenLibrary.Work> discoveryBooks;
    private OpenLibrary.Work work;
    private OpenLibrary.Detail workDetail;
    private Future<?> discoveryTask;
    private int discoveryGeneration, discoveryY;
    private boolean discoveryBusy;
    private ScrollView discoveryScroll;
    private final ExecutorService discoveryWorker = Executors.newSingleThreadExecutor();

    static void putWork(Intent intent, OpenLibrary.Work value) {
        intent.putExtra("olWork", encodeWork(value));
    }
    private static Bundle encodeWork(OpenLibrary.Work value) {
        Bundle out = new Bundle();
        out.putString("id", value.key()); out.putString("title", value.title());
        out.putString("author", value.author()); out.putInt("year", value.year()); out.putInt("cover", value.cover());
        return out;
    }
    private static OpenLibrary.Work decodeWork(Bundle value) {
        return value == null ? null : new OpenLibrary.Work(value.getString("id", ""), value.getString("title", ""),
                value.getString("author", ""), value.getInt("year"), value.getInt("cover"));
    }
    private ReaderOptions theme;
    private SharedPreferences prefs;
    private LinearLayout root, content;
    private EditText input;
    private TextView loadingLabel, resultStatus, pagingLabel;
    private LinearLayout pagingFooter;
    private ReaderSkeleton pagingSkeleton;
    private Button pagingRetry;
    private ListView resultsList, downloadsList;
    private boolean loadingMore, pagingFailed, refreshing, recoverOnRefresh, jobsLoaded;
    private final Set<String> loadedPages = new HashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final CatalogCovers covers = new CatalogCovers();
    private Future<?> task;
    private boolean authors, downloads, busy;
    private boolean openedForDownloads;
    private int generation;
    private int catalogItem = -1, catalogTop;
    private int resultColumns = 1;
    private int downloadRow, downloadTop;
    private boolean askDownloadNotifications;
    private String pendingUrl = "";
    private record Retained(List<Flibusta.Entry> entries, Set<String> pages, List<JSONObject> jobs, boolean jobsLoaded,
            String url, String next, String title, String message, String pending, String failed, boolean pagingFailed,
            List<OpenLibrary.Work> discoveryBooks, OpenLibrary.Detail workDetail, String discoveryError) {}
    private record Session(Bundle frame, Retained data) {}
    private static Session session;
    static void clearSession() { session = null; }
    private String query = "", message = "", currentUrl = "", next = "", feedTitle = "", failedUrl = "";
    private final List<Flibusta.Entry> entries = new ArrayList<>();
    private final Deque<String> history = new ArrayDeque<>();
    private List<JSONObject> jobs = new ArrayList<>();
    private List<JSONObject> orderedDownloads() {
        List<JSONObject> ordered = new ArrayList<>(jobs);
        ordered.sort(Comparator.comparing(job -> !activeJobs.contains(job.optString("id"))));
        return ordered;
    }
    private Set<String> activeJobs = Set.of();
    private BaseAdapter adapter;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (downloads && !busy && !refreshing) { refreshing = true; worker.execute(() -> {
                List<JSONObject> updated = BookDownloads.list(CatalogActivity.this);
                runOnUiThread(() -> { refreshing = false; if (isDestroyed() || !downloads || busy) return;
                    Set<String> active = new HashSet<>();
                    for (JSONObject job : updated) {
                        String id = job.optString("id");
                        if (BookDownloadService.active(id)) active.add(id);
                        else if (recoverOnRefresh && hasWindowFocus() && BookDownloads.pending(job.optString("state")))
                            command("recover", id);
                    }
                    if (hasWindowFocus()) recoverOnRefresh = false;
                    boolean structure = !jobsLoaded || jobs.isEmpty() != updated.isEmpty();
                    jobsLoaded = true;
                    boolean changed = !active.equals(activeJobs) || !jobs.toString().equals(updated.toString());
                    jobs = updated; activeJobs = active;
                    if (structure) {
                        downloadRow = downloadTop = 0;
                        content.removeAllViews();
                        downloadsList = null; adapter = null;
                        downloadsPage();
                    } else if (adapter != null && changed) adapter.notifyDataSetChanged();
                });
            }); }
            handler.postDelayed(this, downloads && !activeJobs.isEmpty() ? 550 : 1000);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state); prefs = getSharedPreferences("reader", MODE_PRIVATE); theme = ReaderOptions.load(prefs, null);
        boolean fromTabs = getCallingActivity() != null;
        boolean openingTab = fromTabs && state == null;
        if (fromTabs && Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        }
        openedForDownloads = state == null ? getIntent().getBooleanExtra(EXTRA_DOWNLOADS, false)
                : state.getBoolean("openedForDownloads");
        boolean opensDiscovery = getIntent().getBooleanExtra(EXTRA_DISCOVERY, false);
        Session previous = state == null && getCallingActivity() != null && !openedForDownloads &&
                !getIntent().hasExtra("olWork") && session != null && session.frame().getBoolean("opensDiscovery") == opensDiscovery
                ? session : null;
        if (previous != null) { state = previous.frame(); clearSession(); }
        downloads = getIntent().getBooleanExtra(EXTRA_DOWNLOADS, false);
        discovery = opensDiscovery;
        work = decodeWork(getIntent().getBundleExtra("olWork"));
        String restoreUrl = "";
        if (state != null) {
            query = state.getString("query", ""); authors = state.getBoolean("authors"); downloads = state.getBoolean("downloads"); restoreUrl = state.getString("url", "");
            discovery = state.getBoolean("discovery", opensDiscovery);
            editions = state.getBoolean("editions");
            work = decodeWork(state.getBundle("olWork"));
            discoveryQuery = state.getString("discoveryQuery", "");
            submittedQuery = state.getString("submittedQuery", "");
            discoveryScope = OpenLibrary.Scope.values()[state.getInt("discoveryScope")];
            topic = OpenLibrary.Topic.values()[state.getInt("discoveryTopic")];
            discoveryY = state.getInt("discoveryY");
            formatFilter = state.getString("formatFilter", "");
            languageFilter = state.getString("languageFilter", "");
            catalogItem = state.getInt("catalogItem"); catalogTop = state.getInt("catalogTop");
            downloadRow = state.getInt("downloadRow"); downloadTop = state.getInt("downloadTop");
            ArrayList<String> saved = state.getStringArrayList("history"); if (saved != null) history.addAll(saved);
        }
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::back);
        if (previous != null) downloads = getIntent().getBooleanExtra(EXTRA_DOWNLOADS, false);
        Retained retained = previous == null ? (Retained) getLastNonConfigurationInstance() : previous.data();
        if (retained != null) {
            entries.addAll(retained.entries()); loadedPages.addAll(retained.pages()); jobs = retained.jobs(); jobsLoaded = retained.jobsLoaded();
            currentUrl = retained.url(); next = retained.next(); feedTitle = retained.title(); message = retained.message();
            restoreUrl = retained.pending();
            failedUrl = retained.failed(); pagingFailed = retained.pagingFailed();
            discoveryBooks = retained.discoveryBooks(); workDetail = retained.workDetail();
            discoveryError = retained.discoveryError();
        }
        setResult(RESULT_OK); render();
        if (!restoreUrl.isEmpty() && !downloads && !discovery) load(restoreUrl, false);
        if (discovery && !downloads) requestDiscovery();
        if (openingTab) ReaderNavigation.arrive(root, content, ReaderNavigation.Motion.take(getIntent()));
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra(EXTRA_DOWNLOADS, false)) switchTab(true);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && askDownloadNotifications) root.post(this::maybeRequestDownloadNotifications);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        saveFrame(state);
        super.onSaveInstanceState(state);
    }
    private void saveFrame(Bundle state) {
        rememberQuery();
        state.putBoolean("opensDiscovery", getIntent().getBooleanExtra(EXTRA_DISCOVERY, false));
        state.putBoolean("discovery", discovery); state.putBoolean("editions", editions);
        if (work != null) state.putBundle("olWork", encodeWork(work));
        state.putString("discoveryQuery", discoveryQuery); state.putString("submittedQuery", submittedQuery);
        state.putInt("discoveryScope", discoveryScope.ordinal()); state.putInt("discoveryTopic", topic.ordinal());
        state.putInt("discoveryY", discoveryScroll != null && work == null ? discoveryScroll.getScrollY() : discoveryY);
        state.putString("formatFilter", formatFilter); state.putString("languageFilter", languageFilter);
        state.putString("query", query); state.putBoolean("authors", authors); state.putBoolean("downloads", downloads);
        state.putBoolean("openedForDownloads", openedForDownloads);
        rememberScroll(); state.putInt("catalogItem", catalogItem); state.putInt("catalogTop", catalogTop);
        state.putInt("downloadRow", downloadRow); state.putInt("downloadTop", downloadTop);
        state.putString("url", pendingUrl.isEmpty() ? currentUrl : pendingUrl); state.putStringArrayList("history", new ArrayList<>(history));
    }
    @Override public Object onRetainNonConfigurationInstance() {
        return new Retained(new ArrayList<>(entries), new HashSet<>(loadedPages), new ArrayList<>(jobs), jobsLoaded,
                currentUrl, next, feedTitle, message, pendingUrl, failedUrl, pagingFailed, discoveryBooks, workDetail, discoveryError);
    }
    @Override public void finish() {
        if (!isFinishing() && getCallingActivity() != null && (!openedForDownloads || !downloads)) {
            Bundle frame = new Bundle();
            saveFrame(frame);
            session = new Session(frame, (Retained) onRetainNonConfigurationInstance());
        }
        super.finish();
        if (Build.VERSION.SDK_INT < 34 && getCallingActivity() != null) overridePendingTransition(0, 0);
    }
    private void rememberScroll() {
        if (downloads && downloadsList != null && downloadsList.isAttachedToWindow() && downloadsList.getChildCount() > 0) {
            downloadRow = downloadsList.getFirstVisiblePosition() * catalogColumns();
            downloadTop = downloadsList.getChildAt(0).getTop();
        }
        if (!downloads && resultsList != null && resultsList.isAttachedToWindow() && resultsList.getChildCount() > 0) {
            int row = resultsList.getFirstVisiblePosition();
            catalogItem = row == 0 ? -1 : (row - 1) * catalogColumns();
            catalogTop = resultsList.getChildAt(0).getTop();
        }
    }
    private int catalogColumns() {
        return editions ? 1 : resultColumns;
    }
    private int gutter(int width) { return Math.max(20, (width - ReaderNavigation.MAX_WIDTH) / 2); }
    private int usableWidth() {
        int width = getResources().getConfiguration().screenWidthDp;
        return width - 2 * gutter(width) - ReaderNavigation.railWidth(this);
    }
    @Override protected void onResume() { super.onResume(); recoverOnRefresh = true; handler.post(refresh); }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    @Override protected void onDestroy() { generation++; if (task != null) task.cancel(true); worker.shutdownNow(); discoveryWorker.shutdownNow(); covers.close(); handler.removeCallbacksAndMessages(null); super.onDestroy(); }
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { back(); }
    private void back() {
        if (downloads && !openedForDownloads) { switchTab(false); requestDiscovery(); return; }
        if (discovery && work != null) {
            cancelDiscovery(); work = null; workDetail = null; render(); requestDiscovery(); return;
        }
        if (editions || !discovery && getIntent().getBooleanExtra(EXTRA_DISCOVERY, false) && history.isEmpty()) {
            ++generation; if (task != null) task.cancel(true);
            if (editions) {
                entries.clear(); loadedPages.clear(); currentUrl = next = feedTitle = message = query = "";
            }
            busy = loadingMore = editions = false; pendingUrl = failedUrl = ""; discovery = true;
            render(); requestDiscovery(); return;
        }
        if (busy) { cancel(); return; }
        if (loadingMore) { generation++; if (task != null) task.cancel(true); loadingMore = false; }
        if (!downloads && !history.isEmpty()) { load(history.pop(), false); return; }
        finish();
    }
    private void cancel() { generation++; if (task != null) task.cancel(true); loadingMore = false; busy = false; pendingUrl = ""; message = feedTitle; render(); }
    private String base() { String value = prefs.getString("catalog", "auto"); return value.equals("auto") ? Flibusta.mirrors(prefs).get(0) : value; }
    private void render() {
        resultColumns = usableWidth() >= 600 && getResources().getConfiguration().fontScale < 1.6f ? 2 : 1;
        discoveryScroll = null; input = null; resultsList = null; downloadsList = null; adapter = null; loadingLabel = null; resultStatus = null; pagingFooter = null;
        root = column(); root.setBackgroundColor(theme.background());
        ReaderOptions.observeWindow(root, () -> { if (!isDestroyed()) { rememberQuery(); rememberScroll(); rememberDiscoveryScroll(); render(); } });
        boolean hasDock = downloads || !editions && (!discovery || work == null);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int gutter = hasDock ? ReaderNavigation.shellGutter(this) : gutter(getResources().getConfiguration().screenWidthDp);
            int bottom = ReaderNavigation.imeBottom(insets);
            if (!hasDock) bottom = Math.max(bottom, ReaderNavigation.bottomPadding(this, insets.getSystemWindowInsetBottom()));
            v.setPadding(dp(gutter) + insets.getSystemWindowInsetLeft(), dp(8) + insets.getSystemWindowInsetTop(),
                    dp(gutter) + insets.getSystemWindowInsetRight(), bottom);
            ReaderNavigation.updateInsets(v, insets);
            return insets; });
        getWindow().setBackgroundDrawable(new ColorDrawable(theme.background()));
        getWindow().getDecorView().setSystemUiVisibility(theme.light() ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        setContentView(root); root.requestApplyInsets();
        LinearLayout mast = row();
        mast.setMinimumHeight(dp(48));
        if (downloads || editions || discovery && work != null || !history.isEmpty() || !discovery && getIntent().getBooleanExtra(EXTRA_DISCOVERY, false)) {
            mast.addView(iconButton(tr("Назад", "Back"), "back", this::back)); space(mast);
        }
        String heading = downloads ? getString(R.string.downloads)
                : editions ? tr("Файлы в OPDS", "Files in OPDS")
                : discovery ? work == null ? tr("Найти книги", "Find books") : tr("О книге", "About the book")
                : tr("Каталог OPDS", "OPDS catalog");
        TextView title = text(heading, 28, theme.ink());
        title.setTag("catalog-heading");
        title.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        mast.addView(title, weight());
        if (!downloads && editions) {
            space(mast); mast.addView(iconButton(tr("Зеркала каталога", "Catalog mirrors"), "more", this::catalogSettings));
        } else if (!downloads && !editions && work == null) {
            space(mast); mast.addView(iconButton(tr("Параметры поиска", "Search options"), "more",
                    discovery ? () -> openOpds(false) : this::searchOptions));
        }
        root.addView(mast);
        gap(root, 12);
        if (editions && !downloads && work != null) {
            LinearLayout titleRow = row();
            titleRow.addView(preview(query.isBlank() ? work.title() : query, 14, theme.muted(), 2), weight());
            space(titleRow);
            titleRow.addView(iconButton(tr("Изменить запрос", "Edit search"), "edit", this::reviseEditionSearch));
            root.addView(titleRow, match()); gap(root, 8);
            if (!busy) editionFilters();
        }
        if (!downloads && (!discovery || work == null) && !editions) searchField();
        content = column(); root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        if (downloads) downloadsPage();
        else if (discovery) discoveryPage();
        else if (busy) loading();
        else if (editions) editionsPage();
        else searchPage();
        if (hasDock) {
            // The dock and transition must outlive remote results and the download-history snapshot.
            View scrolling = downloads || discovery ? content : resultsList;
            ReaderNavigation.add(root, content, scrolling == null ? content : scrolling, theme,
                    downloads ? ReaderNavigation.Tab.DOWNLOADS : ReaderNavigation.Tab.SEARCH, this::navigate);
        }
    }
    private void navigate(ReaderNavigation.Tab tab, ReaderNavigation.Motion motion) {
        if (tab == ReaderNavigation.Tab.DOWNLOADS) { switchTab(true, motion); return; }
        if (tab == ReaderNavigation.Tab.SEARCH) {
            if (downloads && openedForDownloads && getCallingActivity() != null) {
                Intent next = new Intent().putExtra(EXTRA_DISCOVERY, true);
                if (motion != null) motion.put(next);
                setResult(RESULT_OK, next); finish();
            } else if (downloads) { switchTab(false, motion); requestDiscovery(); }
            return;
        }
        boolean settings = tab == ReaderNavigation.Tab.SETTINGS;
        Intent next = new Intent().putExtra(EXTRA_SETTINGS, settings);
        if (motion != null) motion.put(next);
        if (getCallingActivity() != null) setResult(RESULT_OK, next);
        else startActivity(next.setClass(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }
    private void switchTab(boolean value) { switchTab(value, null); }
    private void switchTab(boolean value, ReaderNavigation.Motion motion) {
        rememberQuery(); rememberDiscoveryScroll();
        if (downloads == value) return;
        rememberScroll();
        hideKeyboard();
        generation++; if (task != null) task.cancel(true);
        if (busy) message = feedTitle;
        pendingUrl = ""; busy = false; loadingMore = false; downloads = value;
        if (!value && openedForDownloads) discovery = true;
        render();
        ReaderNavigation.arrive(root, content, motion);
        handler.removeCallbacks(refresh); handler.post(refresh);
    }
    private void rememberDiscoveryScroll() {
        if (discovery && work == null && discoveryScroll != null) discoveryY = discoveryScroll.getScrollY();
    }
    private void cancelDiscovery() {
        discoveryGeneration++;
        if (discoveryTask != null) discoveryTask.cancel(true);
        discoveryBusy = false;
        discoveryError = "";
    }
    private void submitDiscovery() {
        if (discoveryQuery.isBlank()) { focusSearch(); return; }
        hideKeyboard();
        cancelDiscovery();
        submittedQuery = discoveryQuery.strip();
        discoveryY = 0;
        discoveryBooks = null;
        render();
        requestDiscovery();
    }
    private void requestDiscovery() {
        if (!discovery || downloads || discoveryBusy || !discoveryError.isEmpty()
                || (work == null ? discoveryBooks != null : workDetail != null)) return;
        discoveryBusy = true;
        int token = ++discoveryGeneration;
        OpenLibrary.Work selected = work;
        OpenLibrary.Topic selectedTopic = topic;
        OpenLibrary.Scope scope = discoveryScope;
        String term = submittedQuery;
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        discoveryTask = discoveryWorker.submit(() -> {
            try {
                if (selected != null) {
                    OpenLibrary.Detail detail = OpenLibrary.detail(selected);
                    runOnUiThread(() -> receiveDiscovery(token, null, detail, ""));
                } else {
                    List<OpenLibrary.Work> found = term.isBlank()
                            ? OpenLibrary.recommendations(prefs, selectedTopic, locale)
                            : OpenLibrary.search(term, scope, locale);
                    runOnUiThread(() -> receiveDiscovery(token, found, null, ""));
                }
            } catch (Exception error) {
                runOnUiThread(() -> receiveDiscovery(token, null, null,
                        tr("Open Library временно недоступна", "Open Library is temporarily unavailable")));
            }
        });
    }
    private void receiveDiscovery(int token, List<OpenLibrary.Work> books, OpenLibrary.Detail detail, String failure) {
        if (token != discoveryGeneration || isDestroyed() || isFinishing()) return;
        discoveryBusy = false;
        discoveryError = failure;
        if (detail != null) workDetail = detail;
        if (books != null) discoveryBooks = books;
        if (discovery && !downloads && work == null
                && OpenLibrary.queryLocale(submittedQuery, Locale.ROOT).getLanguage().equals("ru")
                && (books == null || books.isEmpty())) {
            searchOpds();
            return;
        }
        if (discovery && !downloads) {
            rememberDiscoveryScroll();
            content.removeAllViews();
            discoveryPage();
        }
    }
    private void selectWork(OpenLibrary.Work value) {
        rememberQuery(); rememberDiscoveryScroll(); hideKeyboard();
        cancelDiscovery(); work = value; workDetail = null;
        render(); requestDiscovery();
    }
    private void chooseTopic(OpenLibrary.Topic value) {
        cancelDiscovery();
        submittedQuery = discoveryQuery = "";
        topic = value; discoveryY = 0; discoveryBooks = null;
        render(); requestDiscovery();
    }
    private String topicTitle(OpenLibrary.Topic value) {
        return switch (value) {
            case ADVENTURE -> tr("Приключения", "Adventure");
            case FANTASY -> tr("Фантастика", "Fantasy");
            case CLASSICS -> tr("Классика", "Classics");
            case MYSTERY -> tr("Детективы", "Mystery");
        };
    }
    private void openOpds(boolean matchWork) {
        rememberQuery(); rememberDiscoveryScroll(); hideKeyboard(); cancelDiscovery();
        discovery = false; editions = matchWork;
        if (!matchWork) {
            if (work != null) {
                entries.clear(); loadedPages.clear();
                currentUrl = next = failedUrl = feedTitle = message = query = "";
            }
            work = null; workDetail = null;
            render();
            return;
        }
        entries.clear(); loadedPages.clear(); history.clear();
        currentUrl = next = failedUrl = feedTitle = message = "";
        formatFilter = languageFilter = "";
        query = work.title(); authors = false;
        try { load(Flibusta.searchUrl(base(), query, false), false); }
        catch (Exception failure) { render(); error(failure); }
    }
    private void discoveryPage() {
        ScrollView scroll = new ScrollView(this);
        discoveryScroll = scroll;
        LinearLayout pane = column(); scroll.addView(pane);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (work != null) {
            workPage(pane);
            Button files = control(tr("Найти файл в OPDS", "Find a file in OPDS"), "search", true, () -> openOpds(true));
            files.setMinimumHeight(dp(52)); content.addView(files, match());
            gap(content, 12);
            return;
        }
        if (!submittedQuery.isBlank()) discoveryScopes(pane);
        if (!discoveryError.isEmpty()) {
            pane.addView(text(discoveryError, 15, theme.error()), match());
            pane.addView(textAction(tr("Повторить", "Retry"), "refresh", () -> {
                discoveryError = ""; render(); requestDiscovery();
            }), match());
        } else if (discoveryBooks == null) {
            boolean featured = submittedQuery.isBlank();
            pane.addView(loadingCaption(featured ? tr("Загружаем подборку…", "Loading recommendations…")
                    : tr("Ищем книги…", "Finding books…")), match());
            gap(pane, 12);
            if (featured) {
                placeholder(pane, ReaderSkeleton.Layout.FEATURED, 148);
                gap(pane, 12);
                ReaderSkeleton.add(pane, theme, ReaderSkeleton.Layout.SHELF, 178);
            } else {
                for (int i = 0; i < 3; i++) placeholder(pane, ReaderSkeleton.Layout.BOOK, 84);
            }
        } else if (discoveryBooks.isEmpty()) {
            pane.addView(text(tr("Книги не найдены", "No matching books"), 20, theme.ink()), match());
            pane.addView(text(tr("Попробуйте другое название или имя автора.", "Try a different title or author."), 14, theme.muted()), match());
        } else if (submittedQuery.isBlank()) {
            TextView weekly = text(tr("КНИГА НЕДЕЛИ", "BOOK OF THE WEEK"), 12, theme.accent());
            weekly.setTypeface(Typeface.DEFAULT_BOLD); pane.addView(weekly); gap(pane, 8);
            int week = (int) (System.currentTimeMillis() / (7 * 86_400_000L));
            OpenLibrary.Work featured = discoveryBooks.get(Math.floorMod(week, discoveryBooks.size()));
            pane.addView(workRow(featured, true), match()); gap(pane, 20);
            pane.addView(sectionTitle(topicTitle(topic)), match()); gap(pane, 8);
            recommendationShelf(pane, featured);
        } else {
            pane.addView(sectionTitle(tr("Книги и авторы", "Books and authors")), match());
            pane.addView(text(tr("Результаты из Open Library", "Results from Open Library"), 12, theme.muted()));
            gap(pane, 8);
            LinkedHashSet<String> authorsFound = new LinkedHashSet<>();
            String term = submittedQuery.toLowerCase(Locale.ROOT);
            for (OpenLibrary.Work book : discoveryBooks) {
                if (discoveryScope == OpenLibrary.Scope.ALL && !book.author().isBlank()
                        && book.author().toLowerCase(Locale.ROOT).contains(term)) authorsFound.add(book.author());
            }
            for (String author : authorsFound.stream().limit(2).collect(Collectors.toList())) {
                pane.addView(textAction(author + tr(" · автор", " · author"), "book", () -> {
                    discoveryScope = OpenLibrary.Scope.AUTHOR; discoveryQuery = author; submitDiscovery();
                }), match());
                gap(pane, 8);
            }
            for (OpenLibrary.Work book : discoveryBooks) { pane.addView(workRow(book, false), match()); gap(pane, 8); }
        }
        gap(pane, 8);
        if (submittedQuery.isBlank()) {
            HorizontalScrollView topics = new HorizontalScrollView(this);
            topics.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = row(); topics.addView(chips);
            for (OpenLibrary.Topic value : OpenLibrary.Topic.values()) {
                if (chips.getChildCount() > 0) space(chips);
                chips.addView(discoveryChip(topicTitle(value), value == topic, () -> chooseTopic(value)));
            }
            pane.addView(topics, match()); gap(pane, 8);
        }
        pane.addView(textAction(submittedQuery.isBlank() ? tr("Открыть каталог OPDS", "Open OPDS catalog")
                : tr("Искать этот запрос в OPDS", "Search OPDS for this query"), "globe", this::searchOpds), match());
        gap(pane, 12);
        scroll.post(() -> scroll.scrollTo(0, discoveryY));
    }
    private void searchOpds() {
        if (submittedQuery.isBlank()) { openOpds(false); return; }
        rememberQuery(); rememberDiscoveryScroll(); hideKeyboard();
        String failureMessage = discoveryError;
        cancelDiscovery();
        discoveryError = failureMessage;
        discovery = false; editions = false; work = null; workDetail = null; input = null;
        entries.clear(); loadedPages.clear(); history.clear();
        currentUrl = next = feedTitle = message = failedUrl = "";
        catalogItem = -1; catalogTop = 0;
        query = submittedQuery;
        authors = discoveryScope == OpenLibrary.Scope.AUTHOR;
        try { load(Flibusta.searchUrl(base(), query, authors), false); }
        catch (Exception failure) { render(); error(failure); }
    }
    private void discoveryScopes(LinearLayout pane) {
        HorizontalScrollView chooser = new HorizontalScrollView(this);
        chooser.setHorizontalScrollBarEnabled(false);
        LinearLayout line = row(); chooser.addView(line);
        String[] names = {tr("Все", "All"), tr("Названия", "Titles"), tr("Авторы", "Authors")};
        for (OpenLibrary.Scope scope : OpenLibrary.Scope.values()) {
            if (line.getChildCount() > 0) space(line);
            line.addView(discoveryChip(names[scope.ordinal()], discoveryScope == scope, () -> {
                rememberQuery(); discoveryScope = scope; submitDiscovery();
            }));
        }
        pane.addView(chooser, match()); gap(pane, 12);
    }
    private Button discoveryChip(String label, boolean selected, Runnable action) {
        Button button = control(label, "", false, action);
        button.setSelected(selected);
        button.setTextColor(selected ? theme.onSelection() : theme.muted());
        button.setBackground(theme.tonalFeedback(shape(selected ? theme.selection() : theme.surface(), 12),
                getResources().getDisplayMetrics().density));
        return button;
    }
    private TextView sectionTitle(String label) {
        TextView heading = text(label, 21, theme.ink());
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        return heading;
    }
    private ImageView discoveryArtwork(OpenLibrary.Work value) {
        ImageView image = new ImageView(this);
        image.setBackground(shape(theme.surfaceHigh(), 8)); image.setClipToOutline(true);
        image.setScaleType(ImageView.ScaleType.CENTER);
        image.setImageDrawable(new ReaderIcon(this, "book", theme.muted()));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        covers.bind(value.coverUrl(), image);
        return image;
    }
    private LinearLayout workRow(OpenLibrary.Work book, boolean featured) {
        LinearLayout row = row();
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        row.setBackground(theme.tonalFeedback(shape(theme.surface(), 16), getResources().getDisplayMetrics().density));
        int width = featured && usableWidth() >= 320 ? 112 : 60;
        row.addView(discoveryArtwork(book), new LinearLayout.LayoutParams(dp(width), dp(width * 3 / 2)));
        space(row);
        LinearLayout copy = column();
        TextView name = preview(book.title(), featured ? 23 : 16, theme.ink(), featured ? 3 : 2);
        name.setTypeface(featured ? Typeface.create("serif", Typeface.BOLD) : Typeface.DEFAULT_BOLD);
        copy.addView(name); gap(copy, 4);
        copy.addView(preview(workMetadata(book), 13, theme.muted(), 2));
        if (featured) {
            gap(copy, 10);
            copy.addView(textAction(tr("О книге", "About the book"), "next", () -> selectWork(book)), match());
        }
        row.addView(copy, weight()); row.setFocusable(true);
        row.setContentDescription(book.title() + ", " + workMetadata(book));
        row.setOnClickListener(v -> selectWork(book));
        return row;
    }
    private String workMetadata(OpenLibrary.Work value) {
        return value.author() + (value.author().isEmpty() || value.year() <= 0 ? "" : " · ")
                + (value.year() <= 0 ? "" : value.year());
    }
    private void recommendationShelf(LinearLayout pane, OpenLibrary.Work featured) {
        List<OpenLibrary.Work> picks = discoveryBooks.stream().filter(book -> !book.equals(featured)).limit(3).collect(Collectors.toList());
        if (getResources().getConfiguration().fontScale >= 1.6f) {
            for (OpenLibrary.Work pick : picks) { pane.addView(workRow(pick, false), match()); gap(pane, 8); }
            return;
        }
        LinearLayout shelf = row(); shelf.setGravity(Gravity.TOP);
        int width = Math.max(64, Math.min(140, (usableWidth() - 16) / 3));
        for (OpenLibrary.Work book : picks) {
            if (shelf.getChildCount() > 0) space(shelf);
            LinearLayout tile = column();
            tile.addView(discoveryArtwork(book), new LinearLayout.LayoutParams(-1, dp(width * 3 / 2)));
            gap(tile, 5); tile.addView(preview(book.title(), 14, theme.ink(), 2));
            tile.setFocusable(true); tile.setContentDescription(book.title() + ", " + workMetadata(book));
            tile.setOnClickListener(v -> selectWork(book));
            shelf.addView(tile, new LinearLayout.LayoutParams(dp(width), -2));
        }
        pane.addView(shelf, match());
    }
    private void workPage(LinearLayout pane) {
        LinearLayout hero = row();
        hero.setPadding(dp(12), dp(12), dp(12), dp(12)); hero.setBackground(shape(theme.surface(), 20));
        int width = usableWidth() >= 330 ? 126 : 76;
        hero.addView(discoveryArtwork(work), new LinearLayout.LayoutParams(dp(width), dp(width * 3 / 2))); space(hero);
        LinearLayout heading = column();
        TextView name = text(work.title(), 24, theme.ink()); name.setTypeface(Typeface.create("serif", Typeface.BOLD));
        heading.addView(name); gap(heading, 6); heading.addView(text(workMetadata(work), 14, theme.muted()));
        if (workDetail != null && !workDetail.subject().isBlank()) {
            gap(heading, 4); heading.addView(preview(workDetail.subject(), 12, theme.muted(), 2));
        }
        hero.addView(heading, weight());
        pane.addView(hero, match()); gap(pane, 16);
        if (workDetail != null && !workDetail.description().isBlank()) {
            pane.addView(sectionTitle(tr("О книге", "About the book"))); gap(pane, 6);
            pane.addView(text(workDetail.description(), 15, theme.muted()), match()); gap(pane, 12);
        } else if (!discoveryError.isEmpty()) pane.addView(text(discoveryError, 14, theme.muted()), match());
        else if (workDetail == null) {
            pane.addView(loadingCaption(tr("Загружаем описание…", "Loading description…")), match());
            gap(pane, 8);
            ReaderSkeleton.add(pane, theme, ReaderSkeleton.Layout.TEXT, 92);
            gap(pane, 12);
        }
        if (!work.url().isEmpty()) pane.addView(textAction(tr("Открыть в Open Library", "Open in Open Library"), "external", () -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(work.url()))); }
            catch (ActivityNotFoundException failure) { error(failure); }
        }), match());
    }
    private void editionFilters() {
        LinearLayout actions = row();
        String allLanguages = tr("Все языки", "All languages"), allFormats = tr("Все форматы", "All formats");
        Button language = discoveryChip(languageFilter.isEmpty() ? allLanguages : languageFilter, !languageFilter.isEmpty(), () -> {
            List<String> labels = new ArrayList<>(); labels.add(allLanguages);
            entries.stream().map(entry -> entry.details().language()).filter(value -> !value.isBlank())
                    .distinct().sorted().limit(20).forEach(labels::add);
            new ReaderDialogs(this, theme).setTitle(tr("Язык", "Language")).setItems(labels.toArray(new String[0]), (d, i) -> {
                languageFilter = i == 0 ? "" : labels.get(i); catalogItem = -1; catalogTop = 0; render();
            }).show();
        });
        Button format = discoveryChip(formatFilter.isEmpty() ? allFormats : formatFilter.toUpperCase(Locale.ROOT),
                !formatFilter.isEmpty(), () -> {
                    String[] labels = {allFormats, "EPUB", "FB2", "TXT"};
                    new ReaderDialogs(this, theme).setTitle(tr("Формат", "Format")).setItems(labels, (d, i) -> {
                        formatFilter = i == 0 ? "" : labels[i].toLowerCase(Locale.ROOT); catalogItem = -1; catalogTop = 0; render();
                    }).show();
                });
        actions.addView(language, weight()); space(actions); actions.addView(format, weight());
        root.addView(actions, match()); gap(root, 8);
    }
    private void editionsPage() {
        if (!failedUrl.isEmpty()) {
            content.addView(textAction(tr("Повторить запрос OPDS", "Retry OPDS search"), "refresh",
                    () -> load(failedUrl, false)), match());
            gap(content, 8);
        }
        content.addView(sectionTitle(tr("Доступные издания", "Available editions")), match());
        gap(content, 8);
        ListView list = list();
        adapter = new BaseAdapter() {
            private List<Flibusta.Entry> available = editionResults();
            @Override public void notifyDataSetChanged() { available = editionResults(); super.notifyDataSetChanged(); }
            public int getCount() { return available.size(); }
            public Object getItem(int i) { return available.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View recycled, ViewGroup parent) { return wrap(editionCard(available.get(i))); }
        };
        attachPaging(list); list.setAdapter(adapter);
        if (adapter.getCount() == 0 && failedUrl.isEmpty()) {
            content.addView(text(tr("Файлы не найдены. Попробуйте название на другом языке.",
                    "No files found. Try the title in another language."), 16, theme.muted()), match());
        }
        content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setSelectionFromTop(catalogItem < 0 ? 0 : catalogItem + 1, catalogTop);
    }
    private List<Flibusta.Entry> editionResults() {
        return entries.stream().filter(Flibusta.Entry::book)
                .filter(item -> languageFilter.isEmpty() || languageFilter.equals(item.details().language()))
                .flatMap(item -> editionFormats(item, formatFilter).stream()).limit(96).collect(Collectors.toList());
    }
    static List<Flibusta.Entry> editionFormats(Flibusta.Entry entry, String formatFilter) {
        List<Flibusta.Acquisition> links = new ArrayList<>();
        if (!entry.format().isEmpty()) links.add(new Flibusta.Acquisition(entry.url(), entry.format()));
        links.addAll(entry.alternatives());
        return links.stream().filter(link -> formatFilter.isEmpty() || formatFilter.equals(link.format()))
                .filter(link -> !link.url().isEmpty()).map(link -> new Flibusta.Entry(entry.title(), entry.author(),
                        entry.summary(), link.url(), link.format(), true, entry.details(), List.of(), entry.cover())).collect(Collectors.toList());
    }
    private View editionCard(Flibusta.Entry entry) {
        LinearLayout card = card();
        String format = entry.format().toUpperCase(Locale.ROOT);
        card.addView(text(format + (entry.details().size().isBlank() ? "" : " · " + entry.details().size()), 12, theme.accent()));
        gap(card, 5);
        TextView title = preview(entry.title(), 16, theme.ink(), 3); title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title); gap(card, 4);
        String language = entry.details().language();
        card.addView(text(entry.author() + (language.isBlank() ? "" : " · " + language), 13, theme.muted()));
        gap(card, 6);
        card.addView(control(tr("Скачать ", "Download ") + format, "download", false, () -> download(entry)), match());
        return card;
    }
    private void reviseEditionSearch() {
        EditText title = field(query, tr("Название или автор", "Title or author"));
        title.setSingleLine();
        new ReaderDialogs(this, theme).setTitle(tr("Поиск файла", "Find a file")).setView(title)
                .setNegativeButton(tr("Отмена", "Cancel"), null).setPositiveButton(tr("Найти", "Find"), (d, which) -> {
                    query = title.getText().toString().strip();
                    try { load(Flibusta.searchUrl(base(), query, false), false); }
                    catch (Exception failure) { error(failure); }
                }).show();
    }
    private void searchField() {
        LinearLayout searchBox = row();
        GradientDrawable outline = shape(theme.background(), 28); outline.setStroke(dp(1), theme.outline());
        searchBox.setBackground(outline); searchBox.setPaddingRelative(dp(4), 0, dp(8), 0);
        String draft = discovery ? discoveryQuery : query;
        input = field(draft, searchHint());
        input.setMinHeight(dp(52));
        input.setTextSize(14);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, "search", theme.muted()), null, null, null);
        input.setCompoundDrawablePadding(dp(8));
        input.setOnFocusChangeListener((v, focused) -> outline.setStroke(dp(focused ? 2 : 1), focused ? theme.accent() : theme.outline()));
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setOnEditorActionListener((v, action, event) -> {
            boolean enter = event != null && (event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER
                    || event.getKeyCode() == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER);
            if (enter) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) search();
                return true;
            }
            if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_DONE) {
                search(); return true;
            }
            return false;
        });
        searchBox.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        Button clear = iconButton(tr("Очистить поиск", "Clear search"), "close", this::clearSearch);
        clear.setVisibility(draft.isEmpty() ? View.GONE : View.VISIBLE);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE); }
            @Override public void afterTextChanged(Editable editable) {}
        });
        searchBox.addView(clear);
        Button submit = iconButton(tr("Найти", "Find"), "forward", this::search);
        submit.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, "forward", theme.accent()), null, null, null);
        LinearLayout.LayoutParams submitParams = (LinearLayout.LayoutParams) submit.getLayoutParams();
        submitParams.setMarginStart(dp(8));
        if (discovery && draft.isEmpty()) submit.setVisibility(View.GONE);
        if (discovery) input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { submit.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE); }
            public void afterTextChanged(Editable editable) {}
        });
        searchBox.addView(submit, submitParams); root.addView(searchBox); gap(root, 8);
    }
    private void searchPage() {
        if (!failedUrl.isEmpty()) {
            LinearLayout parent = !entries.isEmpty() && getResources().getConfiguration().screenHeightDp >= 480 ? root : content;
            Button retry = textAction(tr("Повторить запрос", "Retry search"), "refresh", () -> load(failedUrl, false));
            if (parent == root) {
                LinearLayout.LayoutParams params = match();
                params.bottomMargin = dp(8);
                root.addView(retry, root.indexOfChild(content), params);
            } else {
                content.addView(retry, match()); gap(content, 8);
            }
        }
        if (!message.isEmpty() && (!failedUrl.isEmpty() || query.isBlank() || !history.isEmpty())) {
            resultStatus = text(message, 14, theme.muted());
            resultStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            content.addView(resultStatus); gap(content, 12);
        }
        if (entries.isEmpty() && next.isEmpty()) {
            if (currentUrl.isEmpty() && failedUrl.isEmpty()) content.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1));
            else if (failedUrl.isEmpty()) empty(tr("Ничего не найдено", "No results"),
                    tr("Попробуйте другое название или имя автора.", "Try another title or author."));
            else empty(tr("Каталог недоступен", "Catalog unavailable"),
                    tr("Повторите запрос или проверьте зеркало Флибусты.", "Retry the search or check your Flibusta mirror."));
        }
        else {
            ListView list = list(); adapter = new BaseAdapter() {
                public int getCount() { return (entries.size() + catalogColumns() - 1) / catalogColumns(); }
                public Object getItem(int i) { return entries.get(i * catalogColumns()); }
                public long getItemId(int i) { return i; }
                public View getView(int i, View convert, ViewGroup parent) {
                    LinearLayout line = row(); line.setGravity(Gravity.TOP);
                    for (int col = 0; col < catalogColumns(); col++) {
                        int index = i * catalogColumns() + col;
                        LinearLayout.LayoutParams params = weight();
                        if (col > 0) params.setMarginStart(dp(12));
                        line.addView(index < entries.size() ? resultCard(entries.get(index)) : new View(CatalogActivity.this), params);
                    }
                    return wrap(line);
                }
            }; attachPaging(list); list.setAdapter(adapter); content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            list.setSelectionFromTop(catalogItem < 0 ? 0 : catalogItem / catalogColumns() + 1, catalogTop);
        }
    }
    private View resultCard(Flibusta.Entry entry) {
        LinearLayout card = row();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPaddingRelative(dp(10), dp(8), dp(6), dp(8));
        card.setBackground(shape(theme.surface(), 14));
        if (!entry.book()) {
            Button section = textAction(entry.title(), "folder", () -> {
                history.push(currentUrl.isEmpty() ? base() : currentUrl);
                load(entry.url(), false);
            });
            section.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, "folder", theme.muted()),
                    null, new ReaderIcon(this, "next", theme.muted()), null);
            card.addView(section, weight());
            return card;
        }
        LinearLayout details = row();
        details.setGravity(Gravity.CENTER_VERTICAL);
        details.setMinimumHeight(dp(48));
        details.setFocusable(true);
        String author = entry.author();
        details.setContentDescription(tr("Подробнее: ", "Details: ") + entry.title()
                + (author.isEmpty() ? "" : ", " + author));
        details.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName(Button.class.getName());
            }
        });
        details.setBackground(theme.tonalFeedback(shape(Color.TRANSPARENT, 12), getResources().getDisplayMetrics().density));
        details.setOnClickListener(v -> bookDetails(entry));
        details.addView(artwork(entry), new LinearLayout.LayoutParams(dp(52), dp(78)));
        space(details);
        LinearLayout captions = column();
        captions.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        TextView title = preview(entry.title(), 16, theme.ink(), 2);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        captions.addView(title);
        if (!author.isEmpty()) { gap(captions, 4); captions.addView(preview(author, 14, theme.muted(), 2)); }
        details.addView(captions, weight());
        card.addView(details, weight());
        if (!entry.format().isEmpty()) {
            Button download = iconButton(tr("Скачать: ", "Download: ") + entry.title(), "download", () -> download(entry));
            card.addView(download);
        }
        return card;
    }
    private ImageView artwork(Flibusta.Entry entry) {
        ImageView image = new ImageView(this);
        image.setTag("catalog-cover");
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setBackground(shape(theme.surfaceHigh(), 8));
        image.setClipToOutline(true);
        image.setScaleType(ImageView.ScaleType.CENTER);
        image.setImageDrawable(new ReaderIcon(this, "book", theme.muted()));
        covers.bind(entry.cover(), image);
        return image;
    }
    private void rememberQuery() {
        if (input == null || downloads) return;
        if (discovery) discoveryQuery = input.getText().toString();
        else query = input.getText().toString();
    }
    private String searchHint() {
        if (discovery) return tr("Название, автор или ISBN", "Title, author or ISBN");
        return authors ? tr("Фамилия автора", "Author's name") : tr("Название или автор", "Title or author");
    }
    private void searchOptions() {
        rememberQuery();
        String[] items = {tr("Книги и авторы", "Books and authors"), tr("Только авторы", "Authors only"),
                tr("Разделы каталога", "Browse catalog"), tr("Зеркала Флибусты", "Flibusta mirrors")};
        new ReaderDialogs(this, theme).setTitle(tr("Параметры поиска", "Search options"))
                .setItemIcons(new String[]{"book", "edit", "folder", "globe"})
                .setItems(items, authors ? 1 : 0, (d, which) -> {
                    switch (which) {
                        case 0, 1 -> {
                            boolean author = which == 1;
                            if (author == authors) return;
                            authors = author;
                            if (query.isBlank()) render(); else search();
                        }
                        case 2 -> { history.clear(); load(base(), false); }
                        case 3 -> catalogSettings();
                    }
                }).show();
    }
    private void clearSearch() {
        if (discovery) {
            chooseTopic(topic); focusSearch(); return;
        }
        generation++;
        if (task != null) task.cancel(true);
        busy = loadingMore = pagingFailed = false;
        query = currentUrl = next = feedTitle = message = pendingUrl = failedUrl = "";
        catalogItem = -1; catalogTop = 0;
        entries.clear(); loadedPages.clear(); history.clear();
        render();
        focusSearch();
    }
    private void focusSearch() {
        input.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
    }
    private void hideKeyboard() {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(), 0);
    }
    private void search() {
        rememberQuery();
        if (discovery) { submitDiscovery(); return; }
        String submitted = query.trim().replaceAll("[\\s\\p{Z}]+", " ").trim();
        if (submitted.isEmpty()) { focusSearch(); return; }
        try { history.clear(); load(Flibusta.searchUrl(base(), submitted, authors), false); }
        catch (Exception error) { error(error); }
    }
    private void load(String address, boolean append) {
        if (append) {
            if (loadingMore || next.isEmpty()) return;
            loadingMore = true; pagingFailed = false; updatePaging();
        } else {
            rememberQuery();
            rememberScroll();
            hideKeyboard();
            if (task != null) task.cancel(true);
            loadingMore = false; pagingFailed = false;
            failedUrl = "";
            pendingUrl = address; busy = true; message = tr("Ищем книги…", "Finding books…"); render();
        }
        int token = ++generation;
        boolean automatic = prefs.getString("catalog", "auto").equals("auto");
        boolean filesOnly = editions;
        List<String> mirrors = automatic ? Flibusta.mirrors(prefs) : Collections.singletonList(base());
        task = worker.submit(() -> {
            try {
                java.util.function.BiConsumer<String, Integer> connecting = (host, attempt) -> runOnUiThread(() -> {
                    if (valid(token) && !append && loadingLabel != null)
                        loadingLabel.setText(tr("Подключаемся к ", "Connecting to ") + host
                                + (attempt > 1 ? tr("\nПовторная попытка ", "\nRetry ") + (attempt - 1) : ""));
                });
                Flibusta.Loaded loaded = filesOnly ? Flibusta.loadMirrors(address, mirrors, connecting)
                        : Flibusta.loadSearch(address, mirrors, connecting);
                runOnUiThread(() -> {
                    if (!valid(token)) return;
                    if (automatic) prefs.edit().putString("catalog.last", loaded.base()).apply();
                    if (append) rememberScroll();
                    Flibusta.Entry visibleEntry = append && catalogItem >= 0 && catalogItem < entries.size() ? entries.get(catalogItem) : null;
                    if (!append) { entries.clear(); loadedPages.clear(); currentUrl = loaded.url(); pendingUrl = ""; catalogItem = -1; catalogTop = 0; }
                    loadedPages.add(address); loadedPages.add(loaded.url());
                    Set<String> existing = new HashSet<>(); for (Flibusta.Entry entry : entries) existing.add(entryKey(entry));
                    for (Flibusta.Entry entry : loaded.feed().entries()) if (existing.add(entryKey(entry))) entries.add(entry);
                    boolean sorted = !editions && Flibusta.sortByDownloads(entries);
                    next = loaded.feed().next(); if (loadedPages.contains(next)) next = "";
                    feedTitle = loaded.feed().title(); busy = false; loadingMore = false; pagingFailed = false;
                    message = feedTitle + (entries.isEmpty() ? "" : " · " + entries.size())
                            + (sorted ? tr(" · По скачиваниям среди загруженных", " · Most downloaded among loaded books") : "");
                    if (append) {
                        if (resultStatus != null) resultStatus.setText(message);
                        if (adapter != null) adapter.notifyDataSetChanged();
                        if (sorted && visibleEntry != null && resultsList != null) {
                            catalogItem = entries.indexOf(visibleEntry);
                            resultsList.setSelectionFromTop(catalogItem / catalogColumns() + 1, catalogTop);
                        }
                        updatePaging(); fillViewport();
                    }
                    else render();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!valid(token)) return; busy = false; loadingMore = false;
                    if (append) { pagingFailed = true; updatePaging(); }
                    else {
                        failedUrl = address; pendingUrl = "";
                        message = entries.isEmpty() ? "" : tr("Запрос не выполнен. Показаны предыдущие результаты.", "Search failed. Showing previous results.");
                        render();
                    }
                });
            }
        });
    }
    private static String entryKey(Flibusta.Entry entry) { return entry.url().isEmpty() ? entry.title() + "\n" + entry.author() : entry.url(); }
    private void attachPaging(ListView list) {
        resultsList = list;
        pagingFooter = column();
        pagingFooter.setPadding(dp(12), dp(12), dp(12), dp(16));
        pagingLabel = loadingCaption(""); pagingFooter.addView(pagingLabel);
        pagingSkeleton = ReaderSkeleton.add(pagingFooter, theme, ReaderSkeleton.Layout.BOOK, 64);
        ((LinearLayout.LayoutParams) pagingSkeleton.getLayoutParams()).topMargin = dp(8);
        pagingRetry = control(tr("Повторить", "Retry"), "refresh", false, () -> load(next, true));
        pagingFooter.addView(pagingRetry);
        list.addFooterView(pagingFooter, null, false); updatePaging();
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            boolean scrolling;
            public void onScrollStateChanged(AbsListView view, int state) {
                scrolling = state != SCROLL_STATE_IDLE;
                if (scrolling) maybeLoad(view);
            }
            public void onScroll(AbsListView view, int first, int visible, int total) { if (scrolling) maybeLoad(view); }
            private void maybeLoad(AbsListView view) {
                if (!busy && !loadingMore && !pagingFailed && !next.isEmpty() && view.getLastVisiblePosition() >= view.getCount() - 4) load(next, true);
            }
        });
        fillViewport();
    }
    private void fillViewport() {
        ListView list = resultsList;
        if (list != null) list.postOnAnimation(() -> {
            if (!downloads && list == resultsList && list.isAttachedToWindow() && list.getHeight() > 0 && !busy && !loadingMore && !pagingFailed && !next.isEmpty()
                    && !list.canScrollVertically(1) && !list.canScrollVertically(-1)) load(next, true);
        });
    }
    private void updatePaging() {
        if (pagingFooter == null) return;
        boolean moreEditions = editions && !next.isEmpty() && !loadingMore && !pagingFailed;
        pagingFooter.setVisibility(loadingMore || pagingFailed || moreEditions ? View.VISIBLE : View.GONE);
        pagingSkeleton.setVisibility(loadingMore ? View.VISIBLE : View.GONE);
        pagingLabel.setText(pagingFailed ? tr("Страница недоступна", "Page unavailable") : tr("Загружаем следующие книги…", "Loading more books…"));
        pagingLabel.setVisibility(moreEditions ? View.GONE : View.VISIBLE);
        pagingRetry.setText(moreEditions ? tr("Ещё издания", "More editions") : tr("Повторить", "Retry"));
        pagingRetry.setVisibility(pagingFailed || moreEditions ? View.VISIBLE : View.GONE);
    }
    private boolean valid(int token) { return !isDestroyed() && token == generation; }
    private void bookDetails(Flibusta.Entry entry) {
        LinearLayout page = column();
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(artwork(entry), new LinearLayout.LayoutParams(dp(64), dp(96)));
        space(head);
        if (!entry.author().isEmpty()) head.addView(text(entry.author(), 17, theme.accent()), weight());
        page.addView(head, match());
        gap(page, 16);
        detail(page, tr("Жанры", "Genres"), String.join(" · ", entry.details().genres()));
        detail(page, tr("Язык", "Language"), entry.details().language());
        detail(page, tr("Издательство", "Publisher"), entry.details().publisher());
        detail(page, tr("Дата издания", "Published"), entry.details().issued());
        detail(page, tr("Идентификатор издания", "Edition identifier"), entry.details().identifier());
        detail(page, tr("Форматы загрузки", "Download formats"), downloadFormats(entry));
        detail(page, tr("Размер в каталоге", "Catalog file size"), entry.details().size());
        if (entry.details().downloads() >= 0) { page.addView(text(downloadCount(entry), 14, theme.accent())); gap(page, 16); }
        if (!entry.description().isEmpty()) detail(page, tr("Аннотация", "Description"), entry.description());
        else { page.addView(text(tr("Каталог не предоставил аннотацию.", "No description supplied by the catalog."), 14, theme.muted())); gap(page, 12); }
        if (entry.format().isEmpty()) page.addView(text(tr("У этой записи нет прямой ссылки на EPUB, FB2 или TXT.", "This entry has no direct EPUB, FB2 or TXT link."), 14, theme.muted()));
        ReaderDialogs dialog = new ReaderDialogs(this, theme).setTitle(entry.title()).setView(page)
                .setNegativeButton(tr("Закрыть", "Close"), null);
        if (!entry.format().isEmpty()) dialog.pinActions().setProminentAction()
                .setPositiveButton(tr("Скачать", "Download"), (d, w) -> download(entry));
        dialog.show();
    }
    private void detail(LinearLayout page, String label, String value) {
        if (value.isEmpty()) return;
        page.addView(text(label, 12, theme.muted())); gap(page, 4);
        TextView content = text(value, 16, theme.ink()); content.setTextIsSelectable(true); page.addView(content); gap(page, 14);
    }
    private String downloadCount(Flibusta.Entry entry) {
        return tr("Скачиваний: ", "Downloads: ") + java.text.NumberFormat.getIntegerInstance(getResources().getConfiguration().getLocales().get(0)).format(entry.details().downloads());
    }
    private static String downloadFormats(Flibusta.Entry entry) {
        StringJoiner formats = new StringJoiner(" / ");
        formats.add(entry.format().toUpperCase(Locale.ROOT));
        for (Flibusta.Acquisition link : entry.alternatives()) formats.add(link.format().toUpperCase(Locale.ROOT));
        return formats.toString();
    }
    private void download(Flibusta.Entry entry) {
        try { BookDownloadService.enqueue(this, entry); }
        catch (RuntimeException error) { error(error); return; }
        Toast.makeText(this, tr("Книга добавлена в загрузки", "Added to downloads"), Toast.LENGTH_SHORT).show();
        ReaderNavigation.Motion motion = android.animation.ValueAnimator.areAnimatorsEnabled()
                ? new ReaderNavigation.Motion(ReaderNavigation.Tab.SEARCH, false, android.os.SystemClock.uptimeMillis()) : null;
        switchTab(true, motion);
        askDownloadNotifications = true;
        root.post(this::maybeRequestDownloadNotifications);
    }
    private void maybeRequestDownloadNotifications() {
        if (!askDownloadNotifications || !hasWindowFocus() || isFinishing() || isDestroyed()) return;
        askDownloadNotifications = false;
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("catalog.notificationsRequested", false)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("catalog.notificationsRequested", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 5);
        }
    }
    private void catalogSettings() {
        rememberQuery(); rememberScroll();
        List<String> mirrors = Flibusta.mirrors(prefs);
        List<String> labels = new ArrayList<>(); labels.add(tr("Автоматически", "Automatic"));
        String selected = prefs.getString("catalog", "auto");
        for (String mirror : mirrors) labels.add(mirror.replace("https://", "").replace("/opds", ""));
        labels.add(tr("Добавить зеркало", "Add mirror"));
        if (mirrors.size() > Flibusta.MIRRORS.size()) labels.add(tr("Убрать зеркало", "Remove mirror"));
        int selectedIndex = selected.equals("auto") ? 0 : mirrors.contains(selected) ? mirrors.indexOf(selected) + 1 : -1;
        new ReaderDialogs(this, theme).setTitle(tr("Зеркала каталога", "Catalog mirrors"))
                .setMessage(tr("Авто переключается между адресами и запоминает рабочий. Новое зеркало проверяется перед добавлением.", "Auto switches between addresses and remembers the working one. New mirrors are checked before adding."))
                .setItems(labels.toArray(new String[0]), selectedIndex, (d, which) -> {
                    if (which <= mirrors.size()) { selectSource(which == 0 ? "auto" : mirrors.get(which - 1)); return; }
                    if (which == mirrors.size() + 1) { addMirror(); return; }
                    List<String> custom = new ArrayList<>(mirrors); custom.removeAll(Flibusta.MIRRORS);
                    new ReaderDialogs(this, theme).setTitle(tr("Убрать зеркало", "Remove mirror")).setItems(custom.toArray(new String[0]), (dialog, index) -> {
                        String removed = custom.remove(index); prefs.edit().putString("catalog.mirrors", String.join("\n", custom)).apply();
                        if (prefs.getString("catalog", "auto").equals(removed)) selectSource("auto");
                    }).show();
                }).show();
    }
    private void selectSource(String source) {
        generation++; if (task != null) task.cancel(true); loadingMore = false; busy = false; pendingUrl = "";
        prefs.edit().putString("catalog", source).apply(); currentUrl = ""; history.clear(); entries.clear(); loadedPages.clear();
        next = message = feedTitle = failedUrl = "";
        pagingFailed = false;
        catalogItem = -1; catalogTop = 0;
        if (editions && !query.isBlank()) {
            try { load(Flibusta.searchUrl(base(), query, false), false); }
            catch (Exception failure) { render(); error(failure); }
        } else render();
    }
    private void addMirror() {
        EditText address = field("", "https://…/opds"); address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog form = new ReaderDialogs(this, theme).setTitle(tr("Новое зеркало", "New mirror"))
                .setMessage(tr("HTTPS-адрес Флибусты. Можно указать только домен: /opds добавится автоматически.", "Flibusta HTTPS address. The /opds path is added automatically to a bare domain."))
                .setView(address).setNegativeButton(tr("Отмена", "Cancel"), null).setPositiveButton(tr("Проверить и добавить", "Check & add"), null).show();
        Future<?>[] check = {null};
        form.setOnDismissListener(d -> { if (check[0] != null) check[0].cancel(true); });
        form.getButton(-1).setOnClickListener(v -> {
            final String url;
            try { url = Flibusta.catalog(address.getText().toString()); }
            catch (Exception error) { address.setError(error.getMessage()); return; }
            Button button = form.getButton(-1); button.setEnabled(false); button.setText(tr("Проверяем…", "Checking…")); address.setError(null);
            check[0] = worker.submit(() -> {
                try {
                    Flibusta.load(url);
                    runOnUiThread(() -> {
                        if (isDestroyed() || !form.isShowing()) return;
                        List<String> mirrors = Flibusta.mirrors(prefs); if (!mirrors.contains(url)) mirrors.add(url); mirrors.removeAll(Flibusta.MIRRORS);
                        prefs.edit().putString("catalog.mirrors", String.join("\n", mirrors)).apply();
                        form.dismiss(); selectSource("auto");
                        Toast.makeText(this, tr("Зеркало проверено и добавлено", "Mirror verified and added"), Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception error) { runOnUiThread(() -> {
                    if (isDestroyed() || !form.isShowing()) return;
                    button.setEnabled(true); button.setText(tr("Проверить и добавить", "Check & add"));
                    address.setError(tr("Каталог недоступен: ", "Catalog unavailable: ") + Objects.toString(error.getMessage(), ""));
                }); }
            });
        });
    }
    private void downloadsPage() {
        if (!jobsLoaded) {
            ScrollView scroll = new ScrollView(this);
            LinearLayout panel = column();
            panel.addView(loadingCaption(tr("Загружаем список…", "Loading downloads…")), match());
            gap(panel, 12);
            for (int i = 0; i < 3; i++) placeholder(panel, ReaderSkeleton.Layout.DOWNLOAD, 80);
            scroll.addView(panel);
            content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            return;
        }
        if (jobs.isEmpty()) {
            empty(tr("Загрузок пока нет", "No downloads yet"), tr("Откройте книгу в каталоге и нажмите «Скачать».", "Choose a book in the catalog and tap Download."));
            return;
        }
        ListView list = list(); downloadsList = list;
        int columns = catalogColumns();
        adapter = new BaseAdapter() {
            private List<JSONObject> visibleJobs = orderedDownloads();
            @Override public void notifyDataSetChanged() {
                visibleJobs = orderedDownloads();
                super.notifyDataSetChanged();
            }
            public boolean hasStableIds() { return true; }
            public int getCount() { return (visibleJobs.size() + columns - 1) / columns; }
            public JSONObject getItem(int row) { return visibleJobs.get(row * columns); }
            public long getItemId(int row) { return getItem(row).optString("id").hashCode(); }
            public View getView(int row, View convert, ViewGroup parent) {
                LinearLayout line = convert == null ? row() : (LinearLayout) convert;
                line.setGravity(Gravity.TOP);
                line.setPadding(0, 0, 0, dp(12));
                for (int col = 0; col < columns; col++) {
                    int index = row * columns + col;
                    FrameLayout cell;
                    if (col >= line.getChildCount()) {
                        cell = new FrameLayout(CatalogActivity.this);
                        LinearLayout.LayoutParams params = weight();
                        if (col > 0) params.setMarginStart(dp(12));
                        line.addView(cell, params);
                    } else cell = (FrameLayout) line.getChildAt(col);
                    if (index < visibleJobs.size()) bindDownload(cell, visibleJobs.get(index));
                    else cell.removeAllViews();
                }
                return line;
            }
        };
        list.setAdapter(adapter); content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setSelectionFromTop(downloadRow / columns, downloadTop);
    }
    private void bindDownload(FrameLayout cell, JSONObject job) {
        String id = job.optString("id"), state = job.optString("state");
        boolean active = BookDownloadService.active(id);
        if (!active && BookDownloads.pending(state)) state = "interrupted";
        if (active && (state.equals("error") || state.equals("cancelled"))) state = "queued";
        String author = job.optString("author"), format = job.optString("downloadFormat", job.optString("format")).toUpperCase(Locale.ROOT);
        List<String> identity = List.of(id, state, job.optString("title"), author, format, job.optString("error"), job.optString("book"));
        LinearLayout card = (LinearLayout) cell.getChildAt(0);
        if (card == null || !identity.equals(card.getTag())) {
            cell.removeAllViews();
            card = card();
            GradientDrawable surface = shape(theme.surface(), 16);
            surface.setStroke(dp(1), BookDownloads.pending(state) ? theme.outline() : theme.surfaceHigh());
            card.setBackground(surface); card.setTag(identity);
            boolean pending = BookDownloads.pending(state);
            LinearLayout header = row();
            header.setGravity(Gravity.TOP);
            View symbol = new View(this);
            symbol.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            symbol.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                    shape(pending ? theme.selection() : theme.surfaceHigh(), 12),
                    new ReaderIcon(this, pending ? "download" : "book", pending ? theme.onSelection() : theme.muted())
            }));
            android.graphics.drawable.LayerDrawable symbolLayers = (android.graphics.drawable.LayerDrawable) symbol.getBackground();
            symbolLayers.setLayerSize(1, dp(22), dp(22));
            symbolLayers.setLayerGravity(1, Gravity.CENTER);
            header.addView(symbol, new LinearLayout.LayoutParams(dp(44), dp(44)));
            space(header);
            LinearLayout book = column();
            TextView stage = text(downloadStage(state), 12, state.equals("error") ? theme.error()
                    : pending ? theme.accent() : theme.muted());
            stage.setTypeface(Typeface.DEFAULT_BOLD);
            stage.setTag("download-stage");
            stage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            book.addView(stage); gap(book, 4);
            TextView title = preview(job.optString("title"), 17, theme.ink(), 2);
            title.setTypeface(Typeface.DEFAULT_BOLD); book.addView(title);
            String subtitle = author.isEmpty() ? format : format.isEmpty() ? author : author + " · " + format;
            if (!subtitle.isEmpty()) { gap(book, 4); book.addView(preview(subtitle, 12, theme.muted(), 2)); }
            header.addView(book, weight());
            if (!pending) {
                space(header);
                header.addView(iconButton(tr("Убрать загрузку", "Remove download"), "more", () -> new ReaderDialogs(this, theme)
                        .setTitle(tr("Убрать загрузку?", "Remove download?"))
                        .setMessage(job.optString("title") + "\n" + tr("Добавленная в библиотеку книга останется.", "The imported book will stay in your library."))
                        .setNegativeButton(tr("Отмена", "Cancel"), null)
                        .setPositiveButton(tr("Убрать загрузку", "Remove download"), (d, w) -> command("delete", id)).show()));
            }
            card.addView(header); gap(card, 6);
            TextView status = text("", 13, theme.muted());
            status.setTag("download-status");
            if (!state.equals("downloading")) status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            card.addView(status);
            if (pending) {
                ReaderSkeleton placeholder = ReaderSkeleton.add(card, theme, ReaderSkeleton.Layout.TRACK, 6);
                placeholder.setTag("download-skeleton");
                ((LinearLayout.LayoutParams) placeholder.getLayoutParams()).topMargin = dp(8);
            }
            if (state.equals("downloading")) {
                ProgressBar display = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                display.setTag("download-progress");
                display.setProgressTintList(ColorStateList.valueOf(theme.accent()));
                display.setProgressBackgroundTintList(ColorStateList.valueOf(theme.background()));
                display.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams track = new LinearLayout.LayoutParams(-1, dp(6));
                track.topMargin = dp(8);
                card.addView(display, track);
            }
            if (state.equals("error") && !job.optString("error").isEmpty()) {
                gap(card, 4); card.addView(text(job.optString("error"), 13, theme.error()));
            }
            Button action;
            if (state.equals("complete")) action = control(tr("Читать", "Read"), "book", true, () -> readDownload(job));
            else if (pending) action = control(tr("Отменить", "Cancel"), "close", false, () -> command("cancel", id));
            else action = control(tr("Повторить", "Retry"), "refresh", false, () -> command("start", id));
            action.setGravity(Gravity.CENTER);
            gap(card, 8);
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-2, -2);
            actionParams.gravity = Gravity.END;
            card.addView(action, actionParams);
            cell.addView(card);
        }
        long done = job.optLong("done"), total = job.optLong("total", -1);
        int percent = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
        long rate = job.optLong("rate");
        int retryAttempt = job.optInt("retryAttempt");
        TextView stage = card.findViewWithTag("download-stage");
        String stageText = retryAttempt > 0 && state.equals("downloading")
                ? tr("Восстанавливаем соединение…", "Reconnecting…") : downloadStage(state);
        if (!stageText.contentEquals(stage.getText())) stage.setText(stageText);
        String label = switch (state) {
            case "complete" -> BookDownloads.size(done);
            case "downloading" -> (total > 0 ? percent + "% · " : "") + BookDownloads.size(done)
                    + (total > 0 ? " / " + BookDownloads.size(total) : "")
                    + (rate > 0 ? " · " + BookDownloads.size(rate) + tr("/с", "/s") : "")
                    + (total > done && rate > 0 && percent > 0 ? " · " + tr("осталось ", "left ")
                    + android.text.format.DateUtils.formatElapsedTime((total - done + rate - 1) / rate) : "");
            case "interrupted", "error" -> done > 0 ? tr("Сохранено ", "Kept ") + BookDownloads.size(done) : "";
            default -> "";
        };
        TextView status = card.findViewWithTag("download-status");
        status.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);
        if (!label.contentEquals(status.getText())) status.setText(label);
        ProgressBar progress = card.findViewWithTag("download-progress");
        boolean known = state.equals("downloading") && total > 0;
        View placeholder = card.findViewWithTag("download-skeleton");
        if (placeholder != null) placeholder.setVisibility(known ? View.GONE : View.VISIBLE);
        if (progress != null) {
            progress.setVisibility(known ? View.VISIBLE : View.GONE);
            if (known) progress.setProgress(percent);
        }
    }
    private String downloadStage(String state) {
        return switch (state) {
            case "complete" -> tr("В библиотеке", "In your library");
            case "cancelled" -> tr("Отменено", "Cancelled");
            case "interrupted" -> tr("Загрузка прервана", "Download interrupted");
            case "error" -> tr("Не удалось скачать", "Download failed");
            case "importing" -> tr("Добавляем в библиотеку…", "Adding to library…");
            case "queued" -> tr("В очереди", "Queued");
            default -> tr("Загружается", "Downloading");
        };
    }
    private void readDownload(JSONObject job) {
        String id = job.optString("book");
        if (getCallingActivity() == null) {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_READ_BOOK, id));
        } else setResult(RESULT_OK, new Intent().putExtra(EXTRA_READ_BOOK, id));
        finish();
    }
    private void command(String action, String id) { try { BookDownloadService.command(this, action, id); } catch (RuntimeException error) { error(error); } }
    private void error(Throwable error) { new ReaderDialogs(this, theme).setTitle(tr("Не получилось", "Something went wrong")).setMessage(Objects.toString(error.getMessage(), error.toString())).setPositiveButton("OK", null).show(); }
    private TextView loadingCaption(String message) {
        TextView label = text(message, 14, theme.muted());
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return label;
    }
    private void placeholder(LinearLayout panel, ReaderSkeleton.Layout layout, int height) {
        LinearLayout surface = card();
        ReaderSkeleton.add(surface, theme, layout, height);
        panel.addView(surface, match());
        gap(panel, 8);
    }
    private void loading() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = column();
        LinearLayout header = row();
        loadingLabel = loadingCaption(message);
        header.addView(loadingLabel, weight());
        space(header);
        header.addView(control(tr("Отмена", "Cancel"), "close", false, this::cancel));
        panel.addView(header, match());
        gap(panel, 8);
        for (int i = 0; i < 3; i++) placeholder(panel,
                editions ? ReaderSkeleton.Layout.DOWNLOAD : ReaderSkeleton.Layout.BOOK, 84);
        scroll.addView(panel);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    private void empty(String title, String detail) {
        ScrollView scroll = new ScrollView(this); LinearLayout page = takeHeader(); LinearLayout panel = card();
        TextView heading = text(title, 22, theme.ink()); heading.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        panel.addView(heading); gap(panel, 4); panel.addView(text(detail, 14, theme.muted()));
        if (downloads || !currentUrl.isEmpty() || !failedUrl.isEmpty()) {
            gap(panel, 12);
            String label = downloads ? tr("Найти книги", "Find books") : tr("Изменить запрос", "Change query");
            panel.addView(control(label, "search", true, downloads ? () -> switchTab(false) : this::focusSearch),
                    new LinearLayout.LayoutParams(-2, -2));
        }
        page.addView(panel); scroll.addView(page); content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    private Button iconButton(String description, String icon, Runnable action) {
        Button button = control("", icon, false, action); button.setContentDescription(description); button.setTooltipText(description);
        button.setCompoundDrawablePadding(0); button.setPadding(dp(13), dp(12), dp(13), dp(12));
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setBackground(theme.feedback(shape(theme.background(), 14), getResources().getDisplayMetrics().density)); return button;
    }
    private Button textAction(String label, String icon, Runnable action) {
        Button button = control(label, icon, false, action); button.setTextColor(theme.muted());
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, icon, theme.muted()), null, null, null);
        button.setBackground(theme.feedback(shape(theme.surface(), 14), getResources().getDisplayMetrics().density));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); return button;
    }
    private LinearLayout column() { LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL); return view; }
    private LinearLayout row() { LinearLayout view = new LinearLayout(this); view.setGravity(Gravity.CENTER_VERTICAL); return view; }
    private LinearLayout card() { LinearLayout view = column(); view.setPadding(dp(16), dp(16), dp(16), dp(16)); view.setBackground(shape(theme.surface(), 16)); return view; }
    private ImageView iconTile(String name) {
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(new ReaderIcon(this, name, theme.onSelection()));
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setBackground(shape(theme.selection(), 12));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }
    private View wrap(View child) { LinearLayout wrapper = column(); wrapper.setPadding(0, 0, 0, dp(12)); wrapper.addView(child, match()); return wrapper; }
    private TextView text(String value, int size, int color) { TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color); view.setLineSpacing(dp(3), 1); return view; }
    private TextView preview(String value, int size, int color, int lines) {
        TextView view = text(value, size, color);
        view.setMaxLines(lines);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return view;
    }
    private Button control(String label, String icon, boolean accent, Runnable action) {
        Button button = new Button(this); button.setText(label); button.setTextSize(14); button.setAllCaps(false); button.setMinHeight(dp(48)); button.setMinimumHeight(dp(48)); button.setMinWidth(0); button.setMinimumWidth(0); button.setPadding(dp(12), dp(10), dp(12), dp(10));
        int ink = accent ? theme.onAccent() : theme.ink(); button.setTextColor(ink); button.setStateListAnimator(null);
        int fill = accent ? theme.accent() : downloads ? theme.surface() : theme.surfaceHigh();
        button.setBackground(theme.feedback(shape(fill, 12), getResources().getDisplayMetrics().density));
        if (!icon.isEmpty()) {
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, icon, ink), null, null, null);
            button.setCompoundDrawablePadding(dp(8));
            if (!label.isEmpty()) button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        }
        button.setOnClickListener(v -> action.run()); return button;
    }
    private EditText field(String value, String hint) { EditText view = new EditText(this); view.setSingleLine(); view.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI); view.setText(value); view.setHint(hint); view.setContentDescription(hint); view.setTextSize(16); view.setTextColor(theme.ink()); view.setHintTextColor(theme.muted()); view.setPadding(dp(14), dp(12), dp(14), dp(12)); view.setMinHeight(dp(52)); view.setBackground(theme.feedback(shape(theme.surface(), 16), getResources().getDisplayMetrics().density)); return view; }
    private LinearLayout takeHeader() {
        LinearLayout header = column();
        while (content.getChildCount() > 0) { View view = content.getChildAt(0); content.removeViewAt(0); header.addView(view); }
        return header;
    }
    private ListView list() {
        ListView view = new ListView(this); view.setDivider(null); view.setSelector(new ColorDrawable(Color.TRANSPARENT)); view.setCacheColorHint(Color.TRANSPARENT);
        view.setItemsCanFocus(true);
        if (!downloads) view.addHeaderView(takeHeader(), null, false);
        return view;
    }
    private GradientDrawable shape(int color, int radius) { GradientDrawable shape = new GradientDrawable(); shape.setColor(color); shape.setCornerRadius(dp(radius)); return shape; }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }
    private LinearLayout.LayoutParams match() { return new LinearLayout.LayoutParams(-1, -2); }
    private void gap(LinearLayout parent, int size) { parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(size))); }
    private void space(LinearLayout parent) { parent.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1)); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private String tr(String ru, String en) { return getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? ru : en; }
}
