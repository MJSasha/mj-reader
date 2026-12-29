package com.mjreader;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import java.util.function.Supplier;

import static com.mjreader.EditionSearch.*;
import static com.mjreader.OpenLibrary.Person;

/** Flibusta's OPDS catalog and direct book downloads, using the reader's native controls. */
public class CatalogActivity extends ComponentActivity {
    static final String EXTRA_DOWNLOADS = "downloads", EXTRA_READ_BOOK = "readDownload", EXTRA_SETTINGS = "openSettings";
    static final String EXTRA_LIBRARY = "openLibrary", EXTRA_DISCOVERY = "discover";
    private boolean discovery, editions, authorTab, expanded, allLanguages, languageChosen, fromBrowse;
    private String discoveryQuery = "", submittedQuery = "", discoveryError = "";
    private CatalogSearch search;
    private final Runnable searchObserver = this::searchChanged;
    private Person author;
    private int detailY;
    private final Bundle positions = new Bundle();
    private SearchRows searchRows;
    private Button firstTab, secondTab;
    private record Preparation(long started, Runnable retry) {}
    private final Map<String, Preparation> preparing = new HashMap<>();
    private final Set<String> chooseAgain = new HashSet<>();
    private final Map<String, JSONObject> fileJobs = new HashMap<>();
    private final Runnable debounce = () -> submitDiscovery(false);
    private final BroadcastReceiver queueError = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String url = intent.getStringExtra("url");
            Preparation pending = preparing.remove(url);
            String command = intent.getStringExtra("command"), id = intent.getStringExtra("id");
            Runnable retry = pending != null ? pending.retry() : id == null ? CatalogActivity.this::refreshJobs : () -> command(command, id);
            actionFailed(tr("Не удалось изменить загрузку", "Could not update download"), retry);
            refreshJobs();
        }
    };
    private OpenLibrary.Topic topic = OpenLibrary.Topic.ADVENTURE;
    private List<OpenLibrary.Work> discoveryBooks;
    private OpenLibrary.Work work;
    private OpenLibrary.Detail workDetail;
    private Future<?> discoveryTask;
    private int discoveryGeneration, discoveryY, recommendationX;
    private boolean discoveryBusy;
    private ScrollView discoveryScroll;
    private HorizontalScrollView recommendationScroll;
    private final ExecutorService discoveryWorker = Executors.newSingleThreadExecutor();

    static void putWork(Intent intent, OpenLibrary.Work value) {
        intent.putExtra("olWork", encodeWork(value));
    }
    private static Bundle encodeWork(OpenLibrary.Work value) {
        Bundle out = new Bundle();
        out.putString("id", value.key()); out.putString("title", value.title());
        out.putString("author", value.author()); out.putInt("year", value.year()); out.putInt("cover", value.cover());
        out.putString("originalTitle", value.originalTitle());
        return out;
    }
    private static OpenLibrary.Work decodeWork(Bundle value) {
        return value == null ? null : new OpenLibrary.Work(value.getString("id", ""), value.getString("title", ""),
                value.getString("author", ""), value.getInt("year"), value.getInt("cover"),
                value.getString("originalTitle", value.getString("title", "")));
    }
    private ReaderOptions theme;
    private SharedPreferences prefs;
    private LinearLayout root, content;
    private CatalogScaffold scaffold;
    private ReaderNavigation.Motion openingMotion;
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
    private String downloadAnchor = "";
    private enum DownloadGroup { ACTIVE, RETRY, COMPLETE }
    private record DownloadRow(DownloadGroup group, List<JSONObject> jobs) {
        String key() { return jobs.isEmpty() ? group.name() : jobs.get(0).optString("id"); }
        boolean contains(String key) {
            return key().equals(key) || jobs.stream().anyMatch(job -> job.optString("id").equals(key));
        }
    }
    private String pendingUrl = "";
    private record Retained(List<Flibusta.Entry> entries, Set<String> pages, List<JSONObject> jobs, Set<String> activeJobs, boolean jobsLoaded,
            String url, String next, String title, String message, String pending, String failed, boolean pagingFailed,
            List<OpenLibrary.Work> discoveryBooks, OpenLibrary.Detail workDetail, String discoveryError,
            CatalogSearch search, Person author) {}
    private record Session(Bundle frame, Retained data) {}
    private static Session session;
    static void clearSession() {
        if (session != null && session.data().search() != null) session.data().search().close();
        session = null;
    }
    private String query = "", message = "", currentUrl = "", next = "", feedTitle = "", failedUrl = "";
    private final List<Flibusta.Entry> entries = new ArrayList<>();
    private final Deque<String> history = new ArrayDeque<>();
    private List<JSONObject> jobs = new ArrayList<>();
    private LinearLayout actionError;
    private Set<String> activeJobs = Set.of();
    private BaseAdapter adapter;
    private void refreshJobs() {
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if ((downloads || editions) && !busy && !refreshing) { refreshing = true; worker.execute(() -> {
                List<JSONObject> updated = BookDownloads.list(CatalogActivity.this);
                updated.removeIf(job -> job.optString("state").equals("complete") && !BookDownloads.available(CatalogActivity.this, job));
                runOnUiThread(() -> { refreshing = false; if (isDestroyed() || !downloads && !editions || busy) return;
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
                    fileJobs.clear();
                    for (JSONObject job : jobs) {
                        String key = BookDownloads.fileKey(job);
                        if (!key.isEmpty()) fileJobs.putIfAbsent(key, job);
                        if (active.contains(job.optString("id")) || job.optString("state").equals("complete"))
                            preparing.remove(job.optString("url"));
                    }
                    boolean released = preparing.values().removeIf(item -> SystemClock.elapsedRealtime() - item.started() > 5000);
                    if (!downloads) {
                        if (searchRows != null && (structure || changed || released)) searchRows.update();
                        return;
                    }
                    if (structure) {
                        downloadRow = downloadTop = 0;
                        downloadAnchor = "";
                        content.removeAllViews();
                        downloadsList = null; adapter = null;
                        downloadsPage();
                    } else if (adapter != null && changed) adapter.notifyDataSetChanged();
                });
            }); }
            handler.postDelayed(this, !preparing.isEmpty() ? 200 : !activeJobs.isEmpty() ? 550 : 1000);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        prefs = getSharedPreferences("reader", MODE_PRIVATE); theme = ReaderOptions.load(prefs, null);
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
        if (previous != null) { state = previous.frame(); session = null; }
        downloads = getIntent().getBooleanExtra(EXTRA_DOWNLOADS, false);
        discovery = opensDiscovery;
        work = decodeWork(getIntent().getBundleExtra("olWork"));
        String restoreUrl = "";
        if (state != null) {
            query = state.getString("query", ""); authors = state.getBoolean("authors"); downloads = state.getBoolean("downloads"); restoreUrl = state.getString("url", "");
            discovery = state.getBoolean("discovery", opensDiscovery);
            editions = state.getBoolean("editions"); fromBrowse = state.getBoolean("fromBrowse");
            authorTab = state.getBoolean("authorTab");
            expanded = state.getBoolean("expanded");
            allLanguages = state.getBoolean("allLanguages");
            languageChosen = state.getBoolean("languageChosen");
            if (state.containsKey("chooseAgain")) chooseAgain.addAll(state.getStringArrayList("chooseAgain"));
            detailY = state.getInt("detailY");
            if (state.containsKey("positions")) positions.putAll(state.getBundle("positions"));
            if (state.containsKey("authorName")) author = new Person(state.getString("authorId", ""),
                    state.getString("authorName", ""), List.of(), state.getString("authorFeed", ""));
            work = decodeWork(state.getBundle("olWork"));
            discoveryQuery = state.getString("discoveryQuery", "");
            submittedQuery = state.getString("submittedQuery", "");
            topic = OpenLibrary.Topic.values()[state.getInt("discoveryTopic")];
            discoveryY = state.getInt("discoveryY");
            recommendationX = state.getInt("recommendationX");
            catalogItem = state.getInt("catalogItem"); catalogTop = state.getInt("catalogTop");
            downloadRow = state.getInt("downloadRow"); downloadTop = state.getInt("downloadTop");
            downloadAnchor = state.getString("downloadAnchor", "");
            ArrayList<String> saved = state.getStringArrayList("history"); if (saved != null) history.addAll(saved);
        }
        if (previous != null) downloads = getIntent().getBooleanExtra(EXTRA_DOWNLOADS, false);
        Retained retained = previous == null ? (Retained) getLastCustomNonConfigurationInstance() : previous.data();
        if (retained != null) {
            entries.addAll(retained.entries()); loadedPages.addAll(retained.pages()); jobs = retained.jobs(); jobsLoaded = retained.jobsLoaded();
            activeJobs = retained.activeJobs();
            currentUrl = retained.url(); next = retained.next(); feedTitle = retained.title(); message = retained.message();
            restoreUrl = retained.pending();
            failedUrl = retained.failed(); pagingFailed = retained.pagingFailed();
            discoveryBooks = retained.discoveryBooks(); workDetail = retained.workDetail();
            discoveryError = retained.discoveryError();
            search = retained.search(); author = retained.author();
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(queueError, new IntentFilter(getPackageName() + ".DOWNLOAD_ERROR"), RECEIVER_NOT_EXPORTED);
        else androidx.core.content.ContextCompat.registerReceiver(this, queueError, new IntentFilter(getPackageName() + ".DOWNLOAD_ERROR"),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        if (search != null) search.changed = searchObserver;
        else if (work != null || !submittedQuery.isBlank()) startSession(state == null ? "" : state.getString("anonymous", ""));
        for (JSONObject job : jobs) fileJobs.put(BookDownloads.fileKey(job), job);
        if (openingTab) openingMotion = ReaderNavigation.Motion.take(getIntent());
        setResult(RESULT_OK); render();
        if (!restoreUrl.isEmpty() && !downloads && !discovery) load(restoreUrl, false);
        if (discovery && !downloads) requestDiscovery();
        if (openingTab && scaffold == null) ReaderNavigation.arrive(root, content, openingMotion);
        openingMotion = null;
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra(EXTRA_DOWNLOADS, false)) switchTab(true);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (scaffold != null) scaffold.onWindowFocusChanged(focused);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        saveFrame(state);
        super.onSaveInstanceState(state);
    }
    private void saveFrame(Bundle state) {
        rememberQuery();
        rememberDiscoveryScroll();
        state.putBoolean("opensDiscovery", getIntent().getBooleanExtra(EXTRA_DISCOVERY, false));
        state.putBoolean("discovery", discovery); state.putBoolean("editions", editions);
        if (work != null) {
            state.putBundle("olWork", encodeWork(work));
            if (work.author().isBlank() && search != null && !search.editions.isEmpty())
                state.putString("anonymous", search.editions.get(0).entry.url());
        }
        state.putBoolean("fromBrowse", fromBrowse);
        state.putBoolean("authorTab", authorTab);
        state.putBoolean("expanded", expanded);
        state.putBoolean("allLanguages", allLanguages);
        state.putBoolean("languageChosen", languageChosen);
        state.putStringArrayList("chooseAgain", new ArrayList<>(chooseAgain));
        state.putInt("detailY", detailY);
        state.putBundle("positions", new Bundle(positions));
        if (author != null) {
            state.putString("authorId", author.id()); state.putString("authorName", author.name());
            state.putString("authorFeed", author.feed());
        }
        state.putString("discoveryQuery", discoveryQuery); state.putString("submittedQuery", submittedQuery);
        state.putInt("discoveryTopic", topic.ordinal());
        state.putInt("discoveryY", discoveryY);
        state.putInt("recommendationX", recommendationX);
        state.putString("query", query); state.putBoolean("authors", authors); state.putBoolean("downloads", downloads);
        state.putBoolean("openedForDownloads", openedForDownloads);
        rememberScroll(); state.putInt("catalogItem", catalogItem); state.putInt("catalogTop", catalogTop);
        state.putInt("downloadRow", downloadRow); state.putInt("downloadTop", downloadTop);
        state.putString("downloadAnchor", downloadAnchor);
        state.putString("url", pendingUrl.isEmpty() ? currentUrl : pendingUrl); state.putStringArrayList("history", new ArrayList<>(history));
    }
    @Override public Retained onRetainCustomNonConfigurationInstance() {
        return new Retained(new ArrayList<>(entries), new HashSet<>(loadedPages), new ArrayList<>(jobs), activeJobs, jobsLoaded,
                currentUrl, next, feedTitle, message, pendingUrl, failedUrl, pagingFailed, discoveryBooks, workDetail, discoveryError,
                search, author);
    }
    @Override public void finish() {
        if (!isFinishing() && getCallingActivity() != null && (!openedForDownloads || !downloads)) {
            Bundle frame = new Bundle();
            saveFrame(frame);
            session = new Session(frame, onRetainCustomNonConfigurationInstance());
        }
        super.finish();
        if (Build.VERSION.SDK_INT < 34 && getCallingActivity() != null) overridePendingTransition(0, 0);
    }
    private void rememberScroll() {
        if (downloads && adapter instanceof DownloadsAdapter downloadAdapter && downloadsList != null && downloadsList.isAttachedToWindow()
                && downloadsList.getChildCount() > 0 && downloadsList.getFirstVisiblePosition() < adapter.getCount()) {
            downloadRow = downloadsList.getFirstVisiblePosition();
            downloadTop = downloadsList.getChildAt(0).getTop();
            downloadAnchor = downloadRow == 0 && downloadTop == 0 ? "" : downloadAdapter.getItem(downloadRow).key();
        }
        if (!downloads && !discovery && resultsList != null && resultsList.isAttachedToWindow() && resultsList.getChildCount() > 0) {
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
    @Override protected void onResume() {
        super.onResume();
        recoverOnRefresh = true;
        handler.post(refresh);
        if (discovery && !downloads && search != null) search.refreshIfOld();
    }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    @Override protected void onDestroy() {
        unregisterReceiver(queueError);
        if (search != null && search.changed == searchObserver) {
            search.changed = null;
            if (!isChangingConfigurations() && (session == null || session.data().search() != search)) search.close();
        }
        generation++; if (task != null) task.cancel(true); worker.shutdownNow(); discoveryWorker.shutdownNow(); covers.close(); handler.removeCallbacksAndMessages(null); super.onDestroy(); }
    private void back() {
        if (downloads && !openedForDownloads) { switchTab(false); requestDiscovery(); return; }
        if (discovery && editions) {
            rememberDiscoveryScroll(); editions = false; enterPage(); requestDiscovery(); return;
        }
        if (discovery && work != null) {
            rememberDiscoveryScroll(); cancelDiscovery(); work = null; workDetail = null;
            if (fromBrowse) {
                fromBrowse = discovery = false;
                if (entries.isEmpty() && !currentUrl.isEmpty()) { load(currentUrl, false); return; }
            }
            enterPage(); requestDiscovery(); return;
        }
        if (discovery && author != null) {
            rememberDiscoveryScroll(); author = null; authorTab = true; enterPage(); return;
        }
        if (!discovery && getIntent().getBooleanExtra(EXTRA_DISCOVERY, false) && history.isEmpty()) {
            ++generation; if (task != null) task.cancel(true);
            busy = loadingMore = false; pendingUrl = failedUrl = ""; discovery = true;
            enterPage(); requestDiscovery(); return;
        }
        if (busy) { cancel(); return; }
        if (loadingMore) { generation++; if (task != null) task.cancel(true); loadingMore = false; }
        if (!downloads && !history.isEmpty()) { load(history.pop(), false); return; }
        finish();
    }
    private void cancel() { generation++; if (task != null) task.cancel(true); loadingMore = false; busy = false; pendingUrl = ""; message = feedTitle; render(); }
    private String base() { String value = prefs.getString("catalog", "auto"); return value.equals("auto") ? Flibusta.mirrors(prefs).get(0) : value; }
    // Explicit navigation only. Network responses, downloads and window changes stay still.
    private void enterPage() {
        render();
        ReaderNavigation.enter(content);
    }
    private void render() {
        resultColumns = usableWidth() >= 600 && getResources().getConfiguration().fontScale < 1.6f ? 2 : 1;
        discoveryScroll = null; recommendationScroll = null;
        input = null; resultsList = null; downloadsList = null; adapter = null; loadingLabel = null; resultStatus = null; pagingFooter = null;
        searchRows = null; firstTab = secondTab = null;
        root = column(); root.setBackgroundColor(theme.background());
        ReaderOptions.observeWindow(root, () -> { if (!isDestroyed()) { rememberQuery(); rememberScroll(); rememberDiscoveryScroll(); render(); } });
        boolean hasDock = downloads || !editions && (!discovery || work == null);
        boolean hasBackButton = !downloads && (editions || discovery && work != null
                || !history.isEmpty() || !discovery && getIntent().getBooleanExtra(EXTRA_DISCOVERY, false));
        boolean sharedDock = hasDock && getResources().getConfiguration().screenWidthDp < 600;
        if (sharedDock) {
            root.setPadding(dp(20), dp(8), dp(20), 0);
        } else {
            if (scaffold != null) {
                scaffold = null;
                WindowCompat.setDecorFitsSystemWindows(getWindow(), true);
            }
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
        }
        LinearLayout mast = row();
        mast.setMinimumHeight(dp(48));
        if (hasBackButton) {
            mast.addView(iconButton(tr("Назад", "Back"), "back", this::back)); space(mast);
        }
        String heading = downloads ? getString(R.string.downloads)
                : editions ? tr("Издания", "Editions")
                : discovery ? work == null ? tr("Найти книги", "Find books") : tr("О книге", "About the book")
                : tr("Каталог OPDS", "OPDS catalog");
        TextView title = text(heading, downloads ? 32 : compact() ? 19 : editions ? 22 : 28, theme.ink());
        title.setTag("catalog-heading");
        title.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        if (editions && !downloads && work != null && !compact()) {
            LinearLayout headingCopy = column();
            headingCopy.addView(title);
            headingCopy.addView(preview(downloadFacts(work.title(), work.author()), 14, theme.muted(), 1));
            mast.addView(headingCopy, weight());
        } else mast.addView(title, weight());
        if (!downloads && !discovery && work == null) {
            space(mast); mast.addView(iconButton(tr("Параметры поиска", "Search options"), "more", this::searchOptions));
        }
        root.addView(mast);
        gap(root, compact() ? 4 : 12);
        if (!downloads && (!discovery || work == null) && !editions) searchField();
        actionError = row();
        actionError.setTag("catalog-action-error");
        actionError.setVisibility(View.GONE);
        root.addView(actionError, match());
        content = column(); root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        if (downloads) downloadsPage();
        else if (discovery) discoveryPage();
        else if (busy) loading();
        else searchPage();
        ReaderNavigation.Tab selected = downloads ? ReaderNavigation.Tab.DOWNLOADS : ReaderNavigation.Tab.SEARCH;
        if (sharedDock) {
            if (scaffold == null) {
                scaffold = new CatalogScaffold(this, theme, selected, openingMotion, this::navigate);
                setContentView(scaffold.getView());
            }
            scaffold.show(root, selected, !hasBackButton);
        } else if (hasDock) {
            // The dock and transition must outlive remote results and the download-history snapshot.
            View scrolling = downloads || discovery ? content : resultsList;
            ReaderNavigation.add(root, content, scrolling == null ? content : scrolling, theme,
                    selected, this::navigate);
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
        if (!value && discovery && search != null) search.refreshIfOld();
        render();
        if (scaffold == null) ReaderNavigation.arrive(root, content, motion);
        handler.removeCallbacks(refresh); handler.post(refresh);
    }
    private void rememberDiscoveryScroll() {
        if (searchRows != null) searchRows.remember();
        if (discovery && discoveryScroll != null && discoveryScroll.isLaidOut()) {
            if (work == null) discoveryY = discoveryScroll.getScrollY(); else detailY = discoveryScroll.getScrollY();
        }
        if (recommendationScroll != null && recommendationScroll.isLaidOut()) recommendationX = recommendationScroll.getScrollX();
    }
    private void cancelDiscovery() {
        discoveryGeneration++;
        if (discoveryTask != null) discoveryTask.cancel(true);
        discoveryBusy = false;
        discoveryError = "";
    }
    private boolean compact() {
        var configuration = getResources().getConfiguration();
        return configuration.screenHeightDp < 480 || configuration.fontScale >= 1.6f;
    }
    private void startSession() { startSession(""); }
    private void startSession(String anonymous) {
        if (search != null) search.close();
        List<String> mirrors = prefs.getString("catalog", "auto").equals("auto") ? Flibusta.mirrors(prefs) : List.of(base());
        search = new CatalogSearch(submittedQuery, getResources().getConfiguration().getLocales().get(0), mirrors);
        search.changed = searchObserver;
        search.start();
        if (author != null) search.refine(author);
        if (work != null) {
            Hit hit = new Hit(work);
            if (!anonymous.isEmpty()) hit.keys.add(anonymous);
            search.select(hit);
        }
    }
    private void editDiscovery() {
        handler.removeCallbacks(debounce);
        rememberQuery();
        String term = discoveryQuery.strip();
        if (term.equals(submittedQuery) && search != null) return;
        cancelDiscovery();
        if (search != null) search.close();
        search = null; submittedQuery = ""; expanded = authorTab = false; author = null;
        positions.clear(); chooseAgain.clear(); discoveryY = 0;
        content.removeAllViews();
        searchRows = null; discoveryScroll = null;
        if (term.isEmpty()) { discoveryPage(); requestDiscovery(); }
        else if (term.length() >= 2) handler.postDelayed(debounce, 400);
    }
    private void submitDiscovery(boolean explicit) {
        if (input == null || !discovery || downloads || work != null) return;
        handler.removeCallbacks(debounce);
        if (BaseInputConnection.getComposingSpanStart(input.getText()) >= 0) {
            handler.postDelayed(debounce, 150); return;
        }
        rememberQuery();
        String term = discoveryQuery.strip();
        if (term.isEmpty()) { focusSearch(); return; }
        if (term.length() > 200) { input.setError(queryHint()); return; }
        if (explicit) hideKeyboard();
        if (term.equals(submittedQuery) && search != null) return;
        cancelDiscovery();
        submittedQuery = term;
        startSession();
        content.removeAllViews(); discoveryScroll = null;
        discoveryPage();
    }
    private void searchChanged() {
        if (isFinishing() || isDestroyed() || search == null) return;
        if (!search.lastMirror.isEmpty() && prefs.getString("catalog", "auto").equals("auto"))
            prefs.edit().putString("catalog.last", search.lastMirror).apply();
        if (work != null && search.selected != null) {
            boolean linked = !work.key().equals(search.selected.work.key());
            work = search.selected.work;
            if (linked) { cancelDiscovery(); workDetail = null; requestDiscovery(); }
        }
        if (downloads || !discovery) return;
        if (searchRows != null) searchRows.update();
        else if (work != null) refreshDetail();
    }
    private void refreshDetail() {
        rememberDiscoveryScroll();
        content.removeAllViews(); discoveryPage();
    }
    private void requestDiscovery() {
        if (!discovery || downloads || discoveryBusy || !discoveryError.isEmpty()
                || work == null && !discoveryQuery.isBlank() || work != null && work.key().isEmpty()
                || (work == null ? discoveryBooks != null : workDetail != null)) return;
        discoveryBusy = true;
        int token = ++discoveryGeneration;
        OpenLibrary.Work selected = work;
        OpenLibrary.Topic selectedTopic = topic;
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        discoveryTask = discoveryWorker.submit(() -> {
            try {
                if (selected != null) {
                    OpenLibrary.Detail detail = OpenLibrary.detail(selected);
                    runOnUiThread(() -> receiveDiscovery(token, null, detail, ""));
                } else {
                    List<OpenLibrary.Work> found = OpenLibrary.recommendations(prefs, selectedTopic, locale);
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
        if (discovery && !downloads && !editions) refreshDetail();
    }
    private void selectWork(OpenLibrary.Work value) { selectHit(new Hit(value)); }
    private void selectHit(Hit hit) {
        rememberQuery(); rememberDiscoveryScroll(); hideKeyboard();
        cancelDiscovery();
        if (search == null) startSession();
        if (search.selected == null || !hit.sameWork(search.selected)) {
            allLanguages = languageChosen = false; positions.remove("files"); positions.remove("all");
            search.select(hit);
        }
        work = search.selected.work; workDetail = null; detailY = 0;
        enterPage(); requestDiscovery();
    }
    private void chooseTopic(OpenLibrary.Topic value) {
        cancelDiscovery();
        if (search != null) search.close();
        search = null;
        submittedQuery = discoveryQuery = "";
        topic = value; discoveryY = recommendationX = 0; discoveryBooks = null;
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
    private void browse() {
        rememberQuery(); rememberDiscoveryScroll(); hideKeyboard(); cancelDiscovery();
        discovery = false; work = null; workDetail = null;
        enterPage();
    }
    private void chooseEdition() {
        rememberDiscoveryScroll();
        editions = true;
        recoverOnRefresh = true;
        enterPage();
        refreshJobs();
    }
    private void discoveryPage() {
        recommendationScroll = null;
        if (editions || work == null && !discoveryQuery.isBlank()) {
            if (search == null || !editions && submittedQuery.isBlank()) {
                if (discoveryQuery.strip().length() >= 2) {
                    handler.removeCallbacks(debounce); handler.postDelayed(debounce, 400);
                }
                return;
            }
            searchRows = new SearchRows();
            searchRows.update();
            return;
        }
        ScrollView scroll = new ScrollView(this);
        discoveryScroll = scroll;
        LinearLayout pane = column(); scroll.addView(pane);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (work != null) {
            workPage(pane);
            LinearLayout bottom = compact() ? pane : content;
            if (search != null && search.selected != null) {
                TextView summary = text(availability(search.selected, true), 14, theme.muted());
                summary.setGravity(Gravity.CENTER);
                bottom.addView(summary, match()); gap(bottom, 12);
            }
            Button files = control(tr("Выбрать издание", "Choose edition"), "", true, this::chooseEdition);
            files.setTag("choose-edition");
            files.setMinimumHeight(dp(56));
            // Let the count scroll on short windows. Keep the action within reach.
            LinearLayout actions = getResources().getConfiguration().screenHeightDp < 260 ? pane : content;
            actions.addView(files, match());
            gap(actions, compact() ? 4 : 12);
            scroll.post(() -> scroll.scrollTo(0, detailY));
            return;
        }
        if (!discoveryError.isEmpty()) {
            pane.addView(text(discoveryError, 15, theme.error()), match());
            pane.addView(textAction(tr("Повторить", "Retry"), "refresh", () -> {
                discoveryError = ""; render(); requestDiscovery();
            }), match());
        } else if (discoveryBooks == null) {
            pane.addView(loadingCaption(tr("Загружаем подборку…", "Loading recommendations…")), match());
            gap(pane, 12);
            placeholder(pane, ReaderSkeleton.Layout.FEATURED, 148);
            gap(pane, 12);
            ReaderSkeleton.add(pane, theme, ReaderSkeleton.Layout.SHELF, 178);
        } else if (discoveryBooks.isEmpty()) {
            pane.addView(text(tr("Книги не найдены", "No matching books"), 20, theme.ink()), match());
            pane.addView(text(tr("Попробуйте другое название или имя автора.", "Try a different title or author."), 14, theme.muted()), match());
        } else {
            TextView weekly = sectionTitle(tr("Книга недели", "Book of the week"));
            weekly.setTypeface(Typeface.DEFAULT_BOLD); pane.addView(weekly); gap(pane, 8);
            int week = (int) (System.currentTimeMillis() / (7 * 86_400_000L));
            OpenLibrary.Work featured = discoveryBooks.get(Math.floorMod(week, discoveryBooks.size()));
            pane.addView(workRow(featured, true), match()); gap(pane, 20);
            recommendationShelf(pane, featured);
        }
        gap(pane, 8);
        {
            HorizontalScrollView topics = new HorizontalScrollView(this);
            topics.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = row(); topics.addView(chips);
            for (OpenLibrary.Topic value : OpenLibrary.Topic.values()) {
                if (chips.getChildCount() > 0) space(chips);
                chips.addView(discoveryChip(topicTitle(value), value == topic, () -> chooseTopic(value)));
            }
            pane.addView(topics, match()); gap(pane, 8);
        }
        pane.addView(textAction(tr("Разделы каталога", "Browse catalog"), "globe", this::browse), match());
        gap(pane, 12);
        scroll.post(() -> scroll.scrollTo(0, discoveryY));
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
    private View discoveryArtwork(OpenLibrary.Work value) {
        String url = value == work && search != null && search.selected != null ? search.selected.cover() : value.coverUrl();
        return covers.artwork(this, theme, url, new MainActivity.CoverArt(value.title(), value.title().hashCode()));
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
        HorizontalScrollView carousel = new HorizontalScrollView(this);
        recommendationScroll = carousel;
        carousel.setTag("recommendation-carousel");
        carousel.setHorizontalScrollBarEnabled(false);
        LinearLayout shelf = row(); shelf.setGravity(Gravity.TOP);
        boolean largeText = getResources().getConfiguration().fontScale >= 1.6f;
        int width = largeText ? 152 : Math.max(88, Math.min(148, Math.round((usableWidth() - 16) / 2.75f)));
        for (OpenLibrary.Work book : discoveryBooks) {
            if (book.equals(featured)) continue;
            if (shelf.getChildCount() > 0) space(shelf);
            LinearLayout tile = column();
            tile.addView(discoveryArtwork(book), new LinearLayout.LayoutParams(-1, dp(width * 3 / 2)));
            gap(tile, 5); tile.addView(preview(book.title(), 14, theme.ink(), largeText ? 4 : 2));
            tile.setForeground(theme.tonalFeedback(shape(Color.TRANSPARENT, 8), getResources().getDisplayMetrics().density));
            tile.setFocusable(true); tile.setContentDescription(book.title() + ", " + workMetadata(book));
            tile.setOnClickListener(v -> selectWork(book));
            shelf.addView(tile, new LinearLayout.LayoutParams(dp(width), -2));
        }
        if (shelf.getChildCount() == 0) return;
        TextView heading = sectionTitle(topicTitle(topic));
        heading.setTag("recommendation-heading");
        FrameLayout section = new FrameLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                measureChild(heading, width, height);
                int top = heading.getMeasuredHeight() + dp(8);
                // The title stays fixed while the carousel receives swipes across the section.
                if (shelf.getPaddingTop() != top) shelf.setPadding(0, top, 0, 0);
                super.onMeasure(width, height);
            }
        };
        carousel.addView(shelf, new HorizontalScrollView.LayoutParams(-2, -2));
        section.addView(heading, new FrameLayout.LayoutParams(-1, -2));
        section.addView(carousel, new FrameLayout.LayoutParams(-1, -2));
        pane.addView(section, match());
        if (recommendationX != 0) carousel.post(() -> carousel.scrollTo(recommendationX, 0));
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
        String description = search != null && search.selected != null ? search.selected.summary() : "";
        if (description.isBlank() && workDetail != null) description = workDetail.description();
        if (!description.isBlank()) {
            pane.addView(sectionTitle(tr("Аннотация", "Description"))); gap(pane, 8);
            pane.addView(text(description, 16, theme.muted()), match()); gap(pane, 24);
        } else if (!discoveryError.isEmpty()) {
            pane.addView(text(tr("Не удалось загрузить описание", "Could not load the description"), 14, theme.muted()), match());
            pane.addView(textAction(tr("Повторить", "Retry"), "refresh", () -> {
                discoveryError = ""; requestDiscovery(); refreshDetail();
            }), match());
        }
        if (fromBrowse && search != null && !search.editions.isEmpty()) {
            Flibusta.Details details = search.editions.get(0).entry.details();
            if (!details.genres().isEmpty()) pane.addView(text(String.join(" · ", details.genres()), 14, theme.muted()));
            if (!details.identifier().isEmpty()) pane.addView(text(details.identifier(), 14, theme.muted()));
            if (!details.size().isEmpty()) pane.addView(text(tr("Размер в каталоге ", "Catalog size ") + details.size(), 14, theme.muted()));
            if (details.downloads() >= 0) pane.addView(text(tr("Скачиваний ", "Downloads ") + details.downloads(), 14, theme.muted()));
        }
        if (!work.originalTitle().equals(work.title())) {
            View divider = new View(this); divider.setBackgroundColor(theme.subtleOutline());
            pane.addView(divider, new LinearLayout.LayoutParams(-1, dp(1))); gap(pane, 20);
            pane.addView(text(tr("Оригинальное название", "Original title"), 13, theme.muted()));
            gap(pane, 6); pane.addView(text(work.originalTitle(), 16, theme.ink())); gap(pane, 16);
        }
        if (!work.url().isEmpty() && workDetail == null && description.isBlank() && !discoveryError.isEmpty())
            pane.addView(textAction(tr("Открыть в Open Library", "Open in Open Library"), "external", this::openWorkLink), match());
    }
    private void openWorkLink() {
        try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(work.url()))); }
        catch (ActivityNotFoundException failure) {
            actionFailed(tr("Не удалось открыть ссылку. Установите браузер.", "Could not open the link. Install a browser."), this::openWorkLink);
        }
    }
    static List<Flibusta.Entry> editionFormats(Flibusta.Entry entry, String formatFilter) {
        return entry.files().stream().filter(link -> formatFilter.isEmpty() || formatFilter.equals(link.format()))
                .filter(link -> !link.url().isEmpty()).map(entry::only).collect(Collectors.toList());
    }
    private String preferred() { return search.locale.getLanguage(); }
    private String editionCount(int count) {
        int last = count % 10, pair = count % 100;
        String noun = pair >= 11 && pair <= 14 ? "изданий" : last == 1 ? "издание" : last >= 2 && last <= 4 ? "издания" : "изданий";
        return count + " " + tr(noun, count == 1 ? "edition" : "editions");
    }
    private String languageName(String code) {
        if (code.isEmpty()) return tr("Язык не указан", "Language unknown");
        String name = Locale.forLanguageTag(code).getDisplayLanguage(getResources().getConfiguration().getLocales().get(0));
        return name.isEmpty() ? code : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
    private String inLanguage(String language) {
        return switch (language) {
            case "ru" -> tr("на русском", "in Russian");
            case "en" -> tr("на английском", "in English");
            case "fr" -> tr("на французском", "in French");
            case "de" -> tr("на немецком", "in German");
            case "es" -> tr("на испанском", "in Spanish");
            default -> languageName(language);
        };
    }
    private String availability(Hit hit, boolean detail) {
        int count = hit.count(preferred());
        if (count > 0) return editionCount(count) + " " + inLanguage(preferred());
        if (!hit.editions.isEmpty()) {
            String lang = hit.editions.get(0).language();
            if (hit.count("") == hit.editions.size()) return downloadFacts(editionCount(hit.editions.size()), languageName(""));
            if (hit.editions.size() == hit.count(lang)) return editionCount(hit.count(lang)) + " " + inLanguage(lang);
            return tr("Есть на других языках", "Other languages available");
        }
        if (detail && search.files.busy()) return tr("Проверяем издания…", "Checking editions…");
        if (detail && search.files.error()) return tr("Проверка не завершена", "Check incomplete");
        if (detail && !search.files.more() && !search.references.isEmpty())
            return tr("Издания найдены, файлы недоступны", "Edition details only, no files found");
        return detail ? "" : tr("О книге", "About the book");
    }

    private record Item(String key, Supplier<View> view) {}
    private final class SearchRows extends BaseAdapter {
        private final ListView list = new ListView(CatalogActivity.this);
        private final List<Item> rows = new ArrayList<>();
        private final LinearLayout tabs = row();
        private final Map<String, Long> ids = new HashMap<>();
        private boolean scrolling, deferred;
        private String scope = "";
        private int announced;
        private final Map<String, String> anchors = new HashMap<>();
        private final long started = SystemClock.uptimeMillis();

        SearchRows() {
            firstTab = discoveryChip("", true, () -> change(false));
            secondTab = discoveryChip("", false, () -> change(true));
            tabs.addView(firstTab, weight()); space(tabs); tabs.addView(secondTab, weight());
            tabs.setPadding(0, 0, 0, dp(12));
            if (!compact()) content.addView(tabs, match());
            list.setTag("discovery-list");
            list.setDivider(null);
            list.setItemsCanFocus(true);
            list.setSelector(new ColorDrawable(Color.TRANSPARENT));
            list.setAdapter(this);
            list.setOnScrollListener(new AbsListView.OnScrollListener() {
                public void onScrollStateChanged(AbsListView view, int state) {
                    scrolling = state != SCROLL_STATE_IDLE;
                    if (!scrolling && deferred && searchRows == SearchRows.this) update();
                }
                public void onScroll(AbsListView view, int first, int count, int total) {}
            });
            content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            handler.postDelayed(() -> {
                if (searchRows == this && (editions ? search.files : search.results).busy()) update();
            }, 220);
        }
        private void change(boolean second) {
            remember();
            if (editions) { allLanguages = second; languageChosen = true; }
            else { authorTab = second; author = null; }
            update();
        }
        void remember() {
            int index = list.getFirstVisiblePosition();
            if (index >= rows.size() || list.getChildCount() == 0 || !list.isLaidOut()) return;
            View first = list.getChildAt(0);
            positions.putString(scope, index == 0 && first.getTop() == 0 ? "" : rows.get(index).key());
            positions.putInt(scope + ".top", first.getTop());
            View focus = list.findFocus();
            if (focus != null && focus.getTag() instanceof String tag) positions.putString(scope + ".focus", tag);
        }
        void update() {
            if (scrolling) { deferred = true; return; }
            deferred = false;
            remember();
            if (editions && !languageChosen)
                allLanguages = !search.editions.isEmpty() && search.selected.count("") == search.editions.size();
            scope = editions ? allLanguages ? "all" : "files" : authorTab ? "authors" : author == null ? "books" : "author";
            rows.clear();
            anchors.clear();
            boolean referencesOnly = editions && search.editions.isEmpty() && !search.references.isEmpty()
                    && !search.files.more();
            tabs.setVisibility(referencesOnly ? View.GONE : View.VISIBLE);
            if (compact() && !referencesOnly) add("tabs", () -> tabs);
            if (editions) files(); else books();
            notifyDataSetChanged();
            String key = positions.getString(scope, "");
            key = anchors.getOrDefault(key, key);
            int target = 0;
            for (int i = 0; i < rows.size(); i++) if (rows.get(i).key().equals(key)) { target = i; break; }
            list.setSelectionFromTop(target, target == 0 && key.isEmpty() ? 0 : positions.getInt(scope + ".top"));
            String previous = positions.getString(scope + ".focus");
            String focus = anchors.getOrDefault(previous, previous);
            if (focus != null && !list.isInTouchMode() && (input == null || !input.hasFocus())) list.post(() -> {
                View view = list.findViewWithTag(focus);
                if (view != null && view.isShown()) view.requestFocus();
            });
        }
        private void tab(Button button, String label, boolean selected) {
            button.setText(label); button.setSelected(selected);
            button.setTextColor(selected ? theme.onSelection() : theme.muted());
            button.setBackground(theme.tonalFeedback(shape(selected ? theme.selection() : Color.TRANSPARENT, 12),
                    getResources().getDisplayMetrics().density));
        }
        private void books() {
            tab(firstTab, tr("Книги", "Books"), !authorTab);
            tab(secondTab, tr("Авторы", "Authors"), authorTab);
            int count = 0;
            if (authorTab) {
                for (Person person : search.index.people()) {
                    add("person:" + person.id(), () -> authorCard(person));
                    count++;
                }
                if (!search.index.people().isEmpty()) {
                    Person exact = search.index.people().get(0);
                    if (identifies(exact, submittedQuery)) {
                        boolean header = false;
                        for (Hit hit : search.index.books()) if (hit.matches(exact)) {
                            if (!header) add("by", () -> sectionTitle(tr("Книги автора", "Books by author")));
                            header = true;
                            book(hit);
                        }
                    }
                }
            } else {
                if (author != null) add("filter", () -> textAction(author.name(), "close", CatalogActivity.this::back));
                List<Hit> weak = new ArrayList<>();
                boolean similar = false, exact = false;
                for (Hit hit : search.index.books()) {
                    if (!hit.matches(author)) continue;
                    if (hit.weak() || author == null && hit.score == 1 && hit.editions.isEmpty()) {
                        weak.add(hit);
                        continue;
                    }
                    if (hit.score >= 4) exact = true;
                    else if ((exact || hit.score == 2) && !similar) {
                        add("similar", () -> sectionTitle(tr("Похожие названия", "Similar titles")));
                        similar = true;
                    }
                    book(hit); count++;
                }
                if (!weak.isEmpty()) {
                    if (count > 0) add("weak", () -> textAction(expanded ? tr("Скрыть другие совпадения", "Hide other matches")
                            : tr("Другие совпадения · ", "Other matches · ") + weak.size(), "", () -> { expanded = !expanded; update(); }));
                    if (count == 0 || expanded) weak.forEach(this::book);
                    count += weak.size();
                }
            }
            footer(search.results, count);
        }
        private void book(Hit hit) {
            String key = hit.work.key().isEmpty() && !hit.editions.isEmpty() ? hit.editions.get(0).entry.url() : hit.key;
            for (String alias : hit.keys) if (alias.startsWith("https://")) anchors.put("book:" + alias, "book:" + key);
            add("book:" + key, () -> bookCard(hit));
        }
        private void files() {
            List<Edition> editionsFound = search.editions;
            int count = search.selected.count(preferred()), total = editionsFound.size();
            boolean tentative = search.files.busy() || search.files.error() || search.files.more();
            String local = inLanguage(preferred());
            local = Character.toUpperCase(local.charAt(0)) + local.substring(1);
            tab(firstTab, local + (count == 0 && tentative ? "" : " · " + count), !allLanguages);
            tab(secondTab, tr("Все языки", "All languages") + (total == 0 && tentative ? "" : " · " + total), allLanguages);
            boolean job = false;
            for (Edition e : editionsFound) if (allLanguages || e.language().equals(preferred())) {
                add("edition:" + e.key, () -> editionCard(e));
                job |= current(e) != null || pendingFile(e) != null;
            }
            if (total > 0 && count == 0 && !allLanguages && !tentative) {
                String language = editionsFound.get(0).language();
                boolean one = search.selected.count(language) == total;
                String show = one && !language.isEmpty() ? tr("Показать ", "Show ") + inLanguage(language)
                        : tr("Показать все языки", "Show all languages");
                String heading = search.selected.count("") == total ? languageName("")
                        : preferred().equals("ru") ? tr("На русском пока нет", "No Russian editions yet")
                        : tr("Нет изданий на выбранном языке", "No editions in your language yet");
                add("foreign", () -> messageCard(heading, availability(search.selected, true), show, () -> change(true)));
                add("revise", () -> textAction(tr("Уточнить запрос", "Edit search"), "", CatalogActivity.this::revise));
            }
            if (job) add("jobs", () -> textAction(downloadsLabel(), "", () -> switchTab(true)));
            else if (total > 0 && (count > 0 || allLanguages) && !tentative)
                add("hint", () -> centered(tr("Нажмите на формат, чтобы скачать книгу.", "Tap a format to download the book.")));
            if (!search.others.isEmpty()) {
                add("other", () -> sectionTitle(tr("Другие совпадения", "Other matches")));
                for (Hit hit : search.others) book(hit);
            }
            if (total == 0 && !search.references.isEmpty() && !search.files.more()) {
                if (search.files.busy() || search.files.error()) footer(search.files, 0);
                else add("no-files", () -> {
                    LinearLayout block = column();
                    block.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                    block.addView(sectionTitle(tr("Файлы не найдены", "No files found")));
                    gap(block, 8);
                    block.addView(text(tr("В этом каталоге не удалось найти файл для скачивания.",
                            "No download was found in this catalog."), 16, theme.muted()));
                    return block;
                });
                add("references", () -> sectionTitle(tr("Издания в Open Library", "Editions in Open Library")));
                for (var reference : search.references)
                    add("isbn:" + reference.isbn(), () -> referenceCard(reference));
                add("open-work", () -> textAction(tr("Открыть в Open Library", "Open in Open Library"), "external",
                        CatalogActivity.this::openWorkLink));
                add("revise", () -> textAction(tr("Уточнить запрос", "Edit search"), "", CatalogActivity.this::revise));
            } else footer(search.files, total);
        }
        private View referenceCard(OpenLibrary.EditionTitle reference) {
            LinearLayout card = card();
            String title = downloadFacts(reference.publisher(), reference.year());
            TextView heading = text(title.isEmpty() ? reference.title() : title, 17, theme.ink());
            heading.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(heading);
            gap(card, 4);
            String language = languageName(EditionSearch.language(reference.language()));
            card.addView(text(downloadFacts(language, "ISBN " + reference.isbn()), 14, theme.muted()));
            return card;
        }
        private void footer(CatalogSearch.Lane lane, int count) {
            if (announced == 0 && count > 0) list.announceForAccessibility(tr("Найдено ", "Found ") + count);
            announced = count;
            if (lane.busy()) {
                if (SystemClock.uptimeMillis() - started >= 200) add("loading", () -> {
                    LinearLayout block = column();
                    block.addView(loadingCaption(editions ? tr("Проверяем другие издания…", "Checking other editions…")
                            : tr("Ищем книги…", "Finding books…")));
                    gap(block, 12); placeholder(block, ReaderSkeleton.Layout.BOOK, 90);
                    return block;
                });
                return;
            }
            if (lane.error()) {
                String heading;
                if (editions) heading = count > 0 ? tr("Список изданий может быть неполным", "Some editions may be missing")
                        : tr("Не удалось проверить издания", "Could not check editions");
                else heading = lane.unavailable() ? tr("Поиск недоступен", "Search unavailable")
                        : tr("Показаны не все книги", "Some books may be missing");
                String reason = lane.stale()
                        ? tr("Часть результатов сохранена более пяти минут назад.", "Some results are more than five minutes old.")
                        : tr("Не удалось получить ответ. Повторите запрос.", "A source did not respond. Try again.");
                add("failure", () -> messageCard(heading, reason, tr("Повторить", "Retry"), lane::retry));
                if (count == 0) add("settings", () -> textAction(tr("Настройки каталога", "Catalog settings"), "", CatalogActivity.this::catalogSettings));
            } else if (count == 0 && !lane.more()) {
                String heading = editions ? tr("Издания не найдены", "No editions found") :
                        authorTab ? tr("Авторы не найдены", "No authors found") : tr("Книг не найдено", "No books found");
                add("empty", () -> messageCard(heading, tr("Попробуйте другое название или имя автора.",
                        "Try another title or author."), tr("Изменить запрос", "Edit search"), CatalogActivity.this::revise));
            }
            if (lane.more()) add("more", () -> control(editions ? tr("Ещё издания", "More editions")
                    : tr("Показать ещё", "Show more"), "", false, lane::morePages));
        }
        private void add(String key, Supplier<View> view) { rows.add(new Item(key, view)); }
        @Override public int getCount() { return rows.size(); }
        @Override public Item getItem(int position) { return rows.get(position); }
        @Override public boolean hasStableIds() { return true; }
        @Override public long getItemId(int i) { return ids.computeIfAbsent(rows.get(i).key(), ignored -> (long) ids.size()); }
        @Override public View getView(int i, View recycled, ViewGroup parent) {
            Item item = rows.get(i);
            View view = item.view().get();
            if (view == tabs) return view;
            view.setTag(item.key());
            return wrap(view);
        }
    }

    private void revise() {
        if (work != null) {
            cancelDiscovery(); work = null; workDetail = null; editions = false;
            if (fromBrowse) fromBrowse = discovery = false;
            enterPage(); requestDiscovery();
        }
        if (input != null) input.post(this::focusSearch);
    }
    private TextView centered(String message) {
        TextView label = text(message, 14, theme.muted()); label.setGravity(Gravity.CENTER); return label;
    }
    private LinearLayout messageCard(String title, String detail, String action, Runnable run) {
        LinearLayout block = column(); gap(block, 22);
        block.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        block.addView(sectionTitle(title)); gap(block, 12);
        block.addView(text(detail, 16, theme.muted())); gap(block, 22);
        block.addView(control(action, "", true, run), match());
        return block;
    }
    private View authorCard(Person person) {
        LinearLayout card = card();
        card.addView(sectionTitle(person.name()));
        if (!person.aliases().isEmpty()) card.addView(preview(String.join(" · ", person.aliases()), 14, theme.muted(), 3));
        gap(card, 12);
        card.addView(control(tr("Показать книги", "Show books"), "", false, () -> {
            rememberDiscoveryScroll(); hideKeyboard();
            author = person; authorTab = false; positions.remove("author");
            search.refine(person); enterPage();
        }), match());
        return card;
    }
    private View bookCard(Hit hit) {
        LinearLayout line = row();
        line.setPadding(dp(12), dp(12), dp(12), dp(12));
        line.setBackground(theme.tonalFeedback(shape(theme.surface(), 16), getResources().getDisplayMetrics().density));
        OpenLibrary.Work book = hit.work;
        line.addView(covers.artwork(this, theme, hit.cover(), new MainActivity.CoverArt(book.title(), book.title().hashCode())),
                new LinearLayout.LayoutParams(dp(60), dp(90)));
        space(line);
        LinearLayout labels = column();
        labels.setMinimumHeight(dp(90));
        TextView title = preview(book.title(), 16, theme.ink(), 3);
        title.setTypeface(Typeface.DEFAULT_BOLD); labels.addView(title);
        String by = hit.weak() ? tr("Автор не указан", "Author unknown") : workMetadata(book);
        gap(labels, 3); labels.addView(preview(by, 14, theme.muted(), 2));
        labels.addView(new View(this), new LinearLayout.LayoutParams(1, dp(6), 1));
        boolean selected = search.selected != null && hit.sameWork(search.selected);
        String status = availability(selected ? search.selected : hit, selected);
        if (status.isEmpty()) status = tr("О книге", "About the book");
        labels.addView(text(status, 13, theme.onSelection()));
        line.addView(labels, weight());
        line.setContentDescription(book.title() + ", " + by + ", " + status);
        line.setFocusable(true);
        line.setOnClickListener(v -> {
            if (editions) editions = false;
            selectHit(hit);
        });
        return line;
    }

    private String pendingFile(Edition edition) {
        for (var file : edition.files.values()) if (preparing.containsKey(file.url())) return file.format();
        return null;
    }
    private JSONObject current(Edition edition) {
        if (chooseAgain.contains(edition.key)) return null;
        JSONObject latest = null;
        for (var file : edition.files.values()) {
            String key = "\n" + file.format() + "\n" + file.url();
            JSONObject job = fileJobs.get(BookDownloads.edition(edition.entry.details()) + key);
            if (job == null) job = fileJobs.get(key);
            if (job != null && (latest == null || job.optLong("created") > latest.optLong("created"))) latest = job;
        }
        return latest;
    }
    private String readyLabel(JSONObject job) {
        return prefs.getBoolean("deleted." + job.optString("book"), false)
                ? tr("Восстановить", "Restore") : tr("Читать", "Read");
    }
    private void chooseFile(Edition edition, Flibusta.Acquisition file) {
        if (pendingFile(edition) != null) return;
        chooseAgain.remove(edition.key);
        preparing.put(file.url(), new Preparation(SystemClock.elapsedRealtime(), () -> chooseFile(edition, file)));
        try {
            BookDownloadService.enqueue(this, edition.entry.only(file));
        } catch (RuntimeException error) {
            preparing.remove(file.url());
            actionFailed(tr("Не удалось добавить книгу в загрузки", "Could not queue the book"), () -> chooseFile(edition, file));
        }
        if (searchRows != null) searchRows.update();
        refreshJobs();
    }
    private String fileSize(Flibusta.Acquisition file) {
        return file.bytes() > 0 ? downloadBytes(file.bytes()) : "";
    }
    private View editionCard(Edition edition) {
        LinearLayout card = card();
        var entry = edition.entry;
        String title = downloadFacts(edition.fact("publisher"), edition.fact("year"));
        if (title.isEmpty()) {
            String id = entry.details().recordId();
            String path = Flibusta.bookPath(entry.url());
            if (!path.isEmpty()) id = "№ " + path.split("/")[2];
            if (id.isEmpty()) id = entry.details().identifier();
            if (id.isEmpty()) id = android.net.Uri.parse(entry.url()).getLastPathSegment();
            title = downloadFacts(entry.details().source(), Objects.toString(id, ""));
        }
        if (title.isBlank()) title = entry.title();
        TextView header = text(title, 17, theme.ink());
        header.setTypeface(Typeface.DEFAULT_BOLD); card.addView(header);
        String subtitle = languageName(edition.language());
        if (!edition.fact("translator").isEmpty()) subtitle = downloadFacts(subtitle, tr("Перевод ", "Translated by ") + edition.fact("translator"));
        gap(card, 4); card.addView(text(subtitle, 14, theme.muted()));
        gap(card, 14);
        String preparingFormat = pendingFile(edition);
        JSONObject job = current(edition);
        if (preparingFormat != null) {
            card.addView(text(tr("Подготовка… ", "Preparing… ") + preparingFormat.toUpperCase(Locale.ROOT), 14, theme.accent()));
        } else if (job != null) {
            inlineTransfer(card, edition, job);
        } else {
            int count = edition.files.size();
            boolean stack = usableWidth() < 330 || getResources().getConfiguration().fontScale > 1.1f || count > 2;
            LinearLayout actions = stack ? column() : row();
            Map<String,Integer> seen = new HashMap<>();
            for (var file : edition.files.values()) {
                if (actions.getChildCount() != 0) { if (stack) gap(actions, 8); else space(actions); }
                String format = file.format().toUpperCase(Locale.ROOT);
                if (edition.files.values().stream().filter(f -> f.format().equals(file.format())).count() > 1)
                    format += " · " + seen.merge(format, 1, Integer::sum);
                String size = fileSize(file);
                String verb = tr("Скачать ", "Download ");
                String label = size.isEmpty() ? verb + format : downloadFacts(format, size);
                Button button = control(label, size.isEmpty() ? "" : "download", false, () -> chooseFile(edition, file));
                button.setTextColor(theme.onSelection()); button.setGravity(Gravity.CENTER);
                button.setTextSize(14);
                if (!size.isEmpty()) button.setCompoundDrawablesRelativeWithIntrinsicBounds(
                        new ReaderIcon(this, "download", theme.onSelection()), null, null, null);
                button.setBackground(theme.tonalFeedback(shape(theme.selection(), 14), getResources().getDisplayMetrics().density));
                button.setContentDescription(verb + downloadFacts(format, size) + ", " + title + ", " + subtitle);
                button.setTag("file:" + file.url());
                actions.addView(button, stack ? match() : weight());
            }
            card.addView(actions, match());
        }
        return card;
    }
    private void inlineTransfer(LinearLayout card, Edition edition, JSONObject job) {
        String state = downloadState(job);
        String format = job.optString("downloadFormat", job.optString("format")).toUpperCase(Locale.ROOT);
        long done = job.optLong("done"), total = job.optLong("total", -1);
        boolean stack = compact() || usableWidth() < 310;
        if (state.equals("complete")) {
            LinearLayout ready = stack ? column() : row();
            LinearLayout copy = column();
            copy.addView(text(downloadFacts(format, downloadBytes(done)), 14, theme.muted()));
            String where = prefs.getBoolean("deleted." + job.optString("book"), false)
                    ? tr("В корзине", "In Trash") : tr("В библиотеке", "In library");
            TextView status = text(where, 14, theme.onSelection());
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            copy.addView(status);
            ready.addView(copy, stack ? match() : weight());
            if (stack) gap(ready, 8); else space(ready);
            ready.addView(control(readyLabel(job), "", true, () -> readDownload(job)), stack ? match() : weight());
            card.addView(ready, match());
        } else if (BookDownloads.pending(state)) {
            boolean importing = state.equals("importing");
            int percent = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
            String stage = importing ? tr("Добавляем в библиотеку…", "Adding to library…")
                    : state.equals("queued") ? tr("В очереди", "Queued") : tr("Скачивание ", "Downloading ") + format;
            LinearLayout line = row(); line.addView(text(stage, 14, theme.ink()), weight());
            if (total > 0 && !importing) line.addView(text(percent + "%", 14, theme.accent()));
            card.addView(line, match());
            if (total > 0) {
                gap(card, 8);
                LinearLayout bar = row(); bar.setBackground(shape(theme.surfaceHigh(), 3));
                bar.setWeightSum(100);
                View fill = new View(this); fill.setBackground(shape(theme.accent(), 3));
                bar.addView(fill, new LinearLayout.LayoutParams(0, dp(5), percent));
                card.addView(bar, match());
            }
            if (!importing) {
                gap(card, 6);
                LinearLayout info = row();
                String bytes = downloadBytes(done) + (total > 0 ? tr(" из ", " of ") + downloadBytes(total) : "");
                info.addView(text(bytes, 13, theme.muted()), weight());
                info.addView(iconButton(tr("Отменить загрузку", "Cancel download"), "close", () -> command("cancel", job.optString("id"))));
                card.addView(info, match());
            }
        } else {
            String reason = state.equals("cancelled") ? tr("Отменено", "Cancelled") : switch (job.optString("error")) {
                case "space" -> tr("Недостаточно места", "Not enough space");
                case "size" -> tr("Книга больше 32 МБ", "Book exceeds 32 MB");
                case "file" -> tr("Не удалось открыть файл", "Invalid book file");
                default -> tr("Соединение прервано", "Connection interrupted");
            };
            TextView failure = text(downloadFacts(reason, format), 14, theme.error());
            failure.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            card.addView(failure); gap(card, 10);
            LinearLayout actions = stack ? column() : row();
            actions.addView(control(tr("Повторить", "Retry"), "", false, () -> {
                for (var file : edition.files.values()) {
                    if (file.url().equals(job.optString("url")) && file.format().equals(job.optString("format"))) {
                        chooseFile(edition, file);
                        return;
                    }
                }
            }), stack ? match() : weight());
            if (edition.files.size() > 1) {
                if (stack) gap(actions, 8); else space(actions);
                actions.addView(textAction(tr("Другой формат", "Other format"), "", () -> {
                    chooseAgain.add(edition.key); searchRows.update();
                }), stack ? match() : weight());
            }
            card.addView(actions, match());
        }
    }

    private void searchField() {
        LinearLayout searchBox = row();
        GradientDrawable outline = shape(discovery ? theme.surface() : theme.background(), 28); outline.setStroke(dp(1), theme.outline());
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
        if (discovery) clear.setBackground(theme.tonalFeedback(shape(Color.TRANSPARENT, 18), getResources().getDisplayMetrics().density));
        clear.setVisibility(draft.isEmpty() ? View.GONE : View.VISIBLE);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE); }
            @Override public void afterTextChanged(Editable editable) { if (discovery) editDiscovery(); }
        });
        searchBox.addView(clear);
        Button submit = iconButton(tr("Найти", "Find"), "forward", this::search);
        submit.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, "forward", theme.accent()), null, null, null);
        LinearLayout.LayoutParams submitParams = (LinearLayout.LayoutParams) submit.getLayoutParams();
        submitParams.setMarginStart(dp(8));
        if (!discovery) searchBox.addView(submit, submitParams);
        root.addView(searchBox); gap(root, 8);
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
            resultStatus = text(message, 14, failedUrl.isEmpty() ? theme.muted() : theme.error());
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
        details.setTag("details:" + entry.url());
        return card;
    }
    private View artwork(Flibusta.Entry entry) {
        View image = covers.artwork(this, theme, entry.cover(), new ReaderIcon(this, "book", theme.muted()));
        image.setTag("catalog-cover");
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
            input.setText(""); focusSearch(); return;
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
        if (discovery) { submitDiscovery(true); return; }
        String submitted = query.trim().replaceAll("[\\s\\p{Z}]+", " ").trim();
        if (submitted.isEmpty()) { focusSearch(); return; }
        try {
            String address = Flibusta.searchUrl(base(), submitted, authors);
            history.clear();
            load(address, false);
        } catch (Exception error) { searchError(); }
    }
    private String queryHint() {
        return tr("Введите название или автора до 200 символов", "Enter a title or author up to 200 characters");
    }
    private void searchError() {
        if (query.isBlank() || query.length() > 200) {
            if (input != null) { input.setError(queryHint()); focusSearch(); }
            else actionFailed(queryHint(), this::focusSearch);
        } else actionFailed(tr("Проверьте адрес каталога OPDS", "Check the OPDS catalog address"), this::catalogSettings);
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
        List<String> mirrors = automatic ? Flibusta.mirrors(prefs) : Collections.singletonList(base());
        task = worker.submit(() -> {
            try {
                java.util.function.BiConsumer<String, Integer> connecting = (host, attempt) -> runOnUiThread(() -> {
                    if (valid(token) && !append && loadingLabel != null)
                        loadingLabel.setText(tr("Подключаемся к ", "Connecting to ") + host
                                + (attempt > 1 ? tr("\nПовторная попытка ", "\nRetry ") + (attempt - 1) : ""));
                });
                Flibusta.Loaded loaded = Flibusta.loadSearch(address, mirrors, connecting);
                runOnUiThread(() -> {
                    if (!valid(token)) return;
                    if (automatic) prefs.edit().putString("catalog.last", loaded.base()).apply();
                    if (append) rememberScroll();
                    Flibusta.Entry visibleEntry = append && catalogItem >= 0 && catalogItem < entries.size() ? entries.get(catalogItem) : null;
                    if (!append) {
                        entries.clear(); loadedPages.clear();
                        currentUrl = loaded.url();
                        pendingUrl = ""; catalogItem = -1; catalogTop = 0;
                    }
                    loadedPages.add(address); loadedPages.add(loaded.url());
                    Set<String> existing = new HashSet<>(); for (Flibusta.Entry entry : entries) existing.add(entryKey(entry));
                    for (Flibusta.Entry entry : loaded.feed().entries()) if (existing.add(entryKey(entry))) entries.add(entry);
                    boolean sorted = Flibusta.sortByDownloads(entries);
                    next = loadedPages.contains(loaded.feed().next()) ? "" : loaded.feed().next();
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
        pagingFooter.setVisibility(loadingMore || pagingFailed ? View.VISIBLE : View.GONE);
        pagingSkeleton.setVisibility(loadingMore ? View.VISIBLE : View.GONE);
        pagingLabel.setText(pagingFailed ? tr("Страница недоступна", "Page unavailable") : tr("Загружаем следующие книги…", "Loading more books…"));
        pagingLabel.setVisibility(View.VISIBLE);
        pagingRetry.setText(tr("Повторить", "Retry"));
        pagingRetry.setVisibility(pagingFailed ? View.VISIBLE : View.GONE);
    }
    private boolean valid(int token) { return !isDestroyed() && token == generation; }
    private void bookDetails(Flibusta.Entry entry) {
        rememberQuery(); rememberScroll();
        if (loadingMore) {
            generation++; if (task != null) task.cancel(true); loadingMore = false;
        }
        fromBrowse = discovery = true;
        input = null;
        Hit hit = new Hit(new OpenLibrary.Work("", entry.title(), entry.author(), 0, 0));
        if (!entry.url().isEmpty()) hit.add(entry);
        for (var candidate : entries) {
            if (candidate != entry && candidate.book() && !candidate.url().isEmpty() && hit.accepts(candidate)) hit.add(candidate);
        }
        selectHit(hit);
    }
    private String downloadsLabel() { return tr("Открыть загрузки", "Open downloads"); }
    private void catalogSettings() { catalogSettings(null); }
    private void catalogSettings(String verified) {
        rememberQuery(); rememberScroll();
        List<String> mirrors = Flibusta.mirrors(prefs);
        List<String> labels = new ArrayList<>(); labels.add(tr("Автоматически", "Automatic"));
        String selected = prefs.getString("catalog", "auto");
        if (verified != null && mirrors.remove(verified)) mirrors.add(0, verified);
        for (String mirror : mirrors) {
            String address = mirror.replaceFirst("^https://", "").replaceFirst("/opds$", "");
            labels.add(mirror.equals(verified) ? address + tr(" · Проверено", " · Verified") : address);
        }
        labels.add(tr("Добавить зеркало", "Add mirror"));
        if (mirrors.size() > Flibusta.MIRRORS.size()) labels.add(tr("Убрать зеркало", "Remove mirror"));
        int selectedIndex = selected.equals("auto") ? 0 : mirrors.contains(selected) ? mirrors.indexOf(selected) + 1 : -1;
        new ReaderDialogs(this, theme).setTitle(tr("Зеркала каталога", "Catalog mirrors"))
                .setMessage(tr("Авто переключается между адресами и запоминает рабочий. Новое зеркало проверяется перед добавлением. Текст поиска передаётся выбранному каталогу и Open Library.", "Auto switches between addresses and remembers the working one. New mirrors are checked before adding. Search text is sent to the selected catalog and Open Library."))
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
        if (search != null) {
            author = null; startSession();
        }
        render();
    }
    private void addMirror() {
        EditText address = field("", "https://…/opds"); address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setTag("mirror-address");
        AlertDialog form = new ReaderDialogs(this, theme).setTitle(tr("Новое зеркало", "New mirror"))
                .setMessage(tr("HTTPS-адрес Флибусты. Можно указать только домен: /opds добавится автоматически.", "Flibusta HTTPS address. The /opds path is added automatically to a bare domain."))
                .setView(address).setNegativeButton(tr("Отмена", "Cancel"), null).setPositiveButton(tr("Проверить и добавить", "Check & add"), null).show();
        Future<?>[] check = {null};
        form.setOnDismissListener(d -> { if (check[0] != null) check[0].cancel(true); });
        form.getButton(-1).setTag("mirror-check");
        form.getButton(-1).setOnClickListener(v -> {
            final String url;
            try { url = Flibusta.catalog(address.getText().toString()); }
            catch (Exception error) {
                address.setError(tr("Укажите HTTPS-адрес домена или каталога /opds", "Enter an HTTPS domain or /opds address"));
                return;
            }
            Button button = form.getButton(-1); button.setEnabled(false); button.setText(tr("Проверяем…", "Checking…")); address.setError(null);
            check[0] = worker.submit(() -> {
                try {
                    Flibusta.load(url);
                    runOnUiThread(() -> {
                        if (isDestroyed() || !form.isShowing()) return;
                        List<String> mirrors = Flibusta.mirrors(prefs); if (!mirrors.contains(url)) mirrors.add(url); mirrors.removeAll(Flibusta.MIRRORS);
                        prefs.edit().putString("catalog.mirrors", String.join("\n", mirrors)).apply();
                        form.dismiss();
                        catalogSettings(url);
                    });
                } catch (Exception error) { runOnUiThread(() -> {
                    if (isDestroyed() || !form.isShowing()) return;
                    button.setEnabled(true); button.setText(tr("Проверить и добавить", "Check & add"));
                    address.setError(tr("Не удалось проверить зеркало. Проверьте адрес и повторите.",
                            "Could not verify the mirror. Check the address and try again."));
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
            emptyDownloads();
            return;
        }
        ListView list = list(); downloadsList = list;
        DownloadsAdapter downloadsAdapter = new DownloadsAdapter();
        adapter = downloadsAdapter;
        list.setAdapter(downloadsAdapter);
        content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        int position = Math.min(downloadRow, downloadsAdapter.getCount() - 1);
        for (int i = 0; !downloadAnchor.isEmpty() && i < downloadsAdapter.getCount(); i++) {
            if (downloadsAdapter.getItem(i).contains(downloadAnchor)) { position = i; break; }
        }
        list.setSelectionFromTop(position, downloadTop);
    }

    private final class DownloadsAdapter extends BaseAdapter {
        private final int columns = resultColumns;
        private List<DownloadRow> rows = rows();

        private List<DownloadRow> rows() {
            EnumMap<DownloadGroup, List<JSONObject>> groups = new EnumMap<>(DownloadGroup.class);
            for (JSONObject job : jobs) {
                String state = downloadState(job);
                DownloadGroup group = BookDownloads.pending(state) ? DownloadGroup.ACTIVE
                        : state.equals("complete") ? DownloadGroup.COMPLETE : DownloadGroup.RETRY;
                groups.computeIfAbsent(group, ignored -> new ArrayList<>()).add(job);
            }
            List<DownloadRow> result = new ArrayList<>();
            for (var entry : groups.entrySet()) {
                DownloadGroup group = entry.getKey();
                List<JSONObject> items = entry.getValue();
                if (group == DownloadGroup.ACTIVE) items.sort(Comparator.comparing(j -> downloadState(j).equals("queued")));
                result.add(new DownloadRow(group, List.of()));
                for (int i = 0; i < items.size(); i += columns)
                    result.add(new DownloadRow(group, items.subList(i, Math.min(i + columns, items.size()))));
            }
            return result;
        }

        @Override public void notifyDataSetChanged() {
            List<DownloadRow> next = rows();
            View first = downloadsList == null ? null : downloadsList.getChildAt(0);
            boolean keepTop = first != null && first.getTop() >= 0 && downloadsList.getFirstVisiblePosition() == 0
                    && !rows.isEmpty() && !next.isEmpty() && !rows.get(0).key().equals(next.get(0).key());
            rows = next;
            super.notifyDataSetChanged();
            if (keepTop) downloadsList.setSelectionFromTop(0, 0);
        }
        @Override public int getCount() { return rows.size(); }
        @Override public DownloadRow getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) {
            DownloadRow item = getItem(position);
            return item.jobs().isEmpty() ? item.group().ordinal() : item.key().hashCode();
        }
        @Override public boolean hasStableIds() { return true; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return getItem(position).jobs().isEmpty() ? 0 : 1; }
        @Override public boolean isEnabled(int position) { return getItemViewType(position) != 0; }
        @Override public boolean areAllItemsEnabled() { return false; }

        @Override public View getView(int position, View convert, ViewGroup parent) {
            DownloadRow item = getItem(position);
            if (item.jobs().isEmpty()) {
                TextView title = convert == null ? downloadText("", 15, theme.ink(), true) : (TextView) convert;
                title.setText(switch (item.group()) {
                    case ACTIVE -> tr("В процессе", "In progress");
                    case RETRY -> jobs.stream().anyMatch(job -> downloadState(job).equals("cancelled"))
                            ? tr("Для повтора", "Available to retry") : tr("Не удалось скачать", "Download failed");
                    case COMPLETE -> tr("В библиотеке", "In your library");
                });
                title.setTag("download-group-" + item.group().name());
                title.setPadding(0, dp(position == 0 ? 0 : 13), 0, dp(8));
                if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
                return title;
            }
            LinearLayout line = convert == null ? row() : (LinearLayout) convert;
            line.setGravity(Gravity.TOP);
            line.setPadding(0, 0, 0, dp(8));
            for (int col = 0; col < columns; col++) {
                FrameLayout cell;
                if (col >= line.getChildCount()) {
                    cell = new FrameLayout(CatalogActivity.this);
                    LinearLayout.LayoutParams params = weight();
                    if (col > 0) params.setMarginStart(dp(12));
                    line.addView(cell, params);
                } else cell = (FrameLayout) line.getChildAt(col);
                if (col < item.jobs().size()) bindDownload(cell, item.jobs().get(col));
                else cell.removeAllViews();
            }
            return line;
        }
    }

    private String downloadState(JSONObject job) {
        String state = job.optString("state");
        boolean active = activeJobs.contains(job.optString("id"));
        if (!active && BookDownloads.pending(state)) return "interrupted";
        if (active && (state.equals("error") || state.equals("cancelled"))) return "queued";
        return state;
    }

    private void emptyDownloads() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout panel = column();
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(14), dp(16), dp(14), dp(24));
        panel.addView(downloadIcon("download", 64, 28, true));
        gap(panel, 14);
        TextView heading = downloadText(tr("Загрузок пока нет", "No downloads yet"), 22, theme.ink(), true);
        heading.setGravity(Gravity.CENTER);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        panel.addView(heading, match());
        gap(panel, 6);
        TextView detail = downloadText(tr("Выберите книгу в каталоге. Здесь будет видно, как идёт скачивание.",
                "Choose a book in the catalog to see its download progress here."), 14, theme.muted(), false);
        detail.setGravity(Gravity.CENTER); detail.setMaxWidth(dp(276));
        panel.addView(detail, new LinearLayout.LayoutParams(-2, -2));
        gap(panel, 14);
        Button find = control(getString(R.string.find_books), "search", true, () -> navigate(ReaderNavigation.Tab.SEARCH, null));
        find.setGravity(Gravity.CENTER);
        panel.addView(find, new LinearLayout.LayoutParams(-2, -2));
        scroll.addView(panel);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void bindDownload(FrameLayout cell, JSONObject job) {
        String id = job.optString("id"), state = downloadState(job);
        String name = job.optString("title"), author = job.optString("author");
        String format = job.optString("downloadFormat", job.optString("format")).toUpperCase(Locale.ROOT);
        boolean transfer = state.equals("downloading") || state.equals("importing"), queued = state.equals("queued");
        boolean complete = state.equals("complete"), pending = transfer || queued;
        List<String> identity = List.of(id, state, name, author, format, job.optString("error"), job.optString("book"));
        LinearLayout card = (LinearLayout) cell.getChildAt(0);
        if (card == null || !identity.equals(card.getTag())) {
            cell.removeAllViews();
            card = column(); card.setTag(identity);
            int horizontal = dp(transfer ? 14 : 12), vertical = dp(transfer ? 12 : queued ? 5 : 10);
            card.setPadding(horizontal, vertical, horizontal, vertical);
            GradientDrawable surface = shape(theme.surface(), transfer ? 20 : 16);
            if (transfer) surface.setStroke(dp(1), theme.surfaceHigh());
            card.setBackground(surface);
            LinearLayout header = row();
            boolean stackAction = !pending && getResources().getConfiguration().fontScale >= 1.6f;
            if (pending || complete) {
                header.addView(downloadIcon(transfer ? "download" : queued ? "clock" : "book",
                        transfer ? 40 : queued ? 36 : 34, 20, transfer));
                space(header);
            }
            LinearLayout book = column();
            TextView title = downloadText(name, transfer ? 17 : queued ? 16 : 15, theme.ink(), true);
            book.addView(title, match()); gap(book, 2);
            String metadata = transfer ? downloadFacts(author, format) : queued ? downloadFacts(tr("В очереди", "Queued"), format) : "";
            TextView status = downloadText(metadata, 13, theme.muted(), false);
            status.setTag(transfer || queued ? "download-stage" : "download-status");
            status.setVisibility(metadata.isEmpty() && pending ? View.GONE : View.VISIBLE);
            book.addView(status, match());
            header.addView(book, weight());
            Button action;
            if (pending) {
                action = iconButton(tr("Отменить загрузку", "Cancel download"), "close", () -> command("cancel", id));
                action.setTag("download-cancel");
                action.setText(null);
                ReaderIcon icon = new ReaderIcon(this, "close", theme.muted());
                icon.setBounds(0, 0, dp(19), dp(19));
                action.setCompoundDrawablesRelative(icon, null, null, null);
                action.setPadding(dp(14), 0, dp(14), 0);
                action.setBackground(theme.tonalFeedback(shape(Color.TRANSPARENT, 14), getResources().getDisplayMetrics().density));
            } else {
                String label = complete ? readyLabel(job) : tr("Повторить", "Retry");
                action = control(label, "", false, () -> { if (complete) readDownload(job); else command("start", id); });
                action.setTextSize(13); action.setTypeface(Typeface.DEFAULT_BOLD); action.setGravity(Gravity.CENTER);
                action.setMinWidth(dp(48)); action.setMinimumWidth(dp(48));
                action.setBackground(theme.tonalFeedback(shape(theme.selection(), 14), getResources().getDisplayMetrics().density));
                action.setTextColor(theme.light() ? theme.ink() : theme.accent());
                // Keep history removal separate from retry and reading, with a named accessibility action.
                View.OnLongClickListener remove = view -> { confirmRemoveDownload(id, name); return true; };
                card.setOnLongClickListener(remove);
                action.setOnLongClickListener(remove);
                action.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View view, android.view.accessibility.AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(view, info);
                        info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, tr("Убрать загрузку", "Remove download")));
                    }
                });
            }
            if (stackAction) {
                card.addView(header, match()); gap(card, 8);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
                params.gravity = Gravity.END; card.addView(action, params);
            } else {
                space(header); header.addView(action); card.addView(header, match());
            }
            if (transfer) addDownloadProgress(card);
            cell.addView(card);
        }
        if (queued) return;
        long done = job.optLong("done"), total = job.optLong("total", -1);
        if (transfer) {
            updateDownloadProgress(card, job, state, done, total);
        } else {
            String reason = state.equals("cancelled") ? tr("Отменено", "Cancelled") : state.equals("interrupted")
                    ? tr("Загрузка прервана", "Download interrupted") : tr("Не удалось скачать книгу", "Could not download the book");
            String detail = complete ? downloadFacts(format, downloadBytes(done)) : reason;
            if (!complete && done > 0) detail += "\n" + tr("Сохранено ", "Kept ") + downloadBytes(done);
            setDownloadText(card.findViewWithTag("download-status"), detail);
        }
    }

    private void addDownloadProgress(LinearLayout card) {
        gap(card, 11);
        LinearLayout metrics = row(); metrics.setGravity(Gravity.BOTTOM);
        TextView percent = downloadText("", 28, theme.accent(), true); percent.setTag("download-percent");
        metrics.addView(percent, weight());
        TextView eta = downloadText("", 13, theme.ink(), false); eta.setTag("download-eta");
        eta.setGravity(Gravity.END); eta.setPadding(dp(8), 0, 0, dp(2));
        metrics.addView(eta, weight()); card.addView(metrics, match());
        FrameLayout track = new FrameLayout(this);
        track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ReaderSkeleton placeholder = new ReaderSkeleton(this, theme, ReaderSkeleton.Layout.TRACK);
        placeholder.setTag("download-skeleton"); track.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        Drawable fill = new ScaleDrawable(shape(theme.accent(), 3), Gravity.START, 1f, -1f);
        LayerDrawable meter = new LayerDrawable(new Drawable[]{shape(theme.surfaceHigh(), 3), fill});
        meter.setId(0, android.R.id.background); meter.setId(1, android.R.id.progress);
        progress.setProgressDrawable(meter); progress.setTag("download-progress");
        track.addView(progress, new FrameLayout.LayoutParams(-1, -1));
        gap(card, 5); card.addView(track, new LinearLayout.LayoutParams(-1, dp(6)));
        TextView bytes = downloadText("", 12, theme.muted(), false); bytes.setTag("download-status");
        gap(card, 5); card.addView(bytes, match());
    }

    private void updateDownloadProgress(LinearLayout card, JSONObject job, String state, long done, long total) {
        boolean known = state.equals("downloading") && total > 0;
        View skeleton = card.findViewWithTag("download-skeleton");
        ProgressBar track = card.findViewWithTag("download-progress");
        skeleton.setVisibility(known ? View.GONE : View.VISIBLE); track.setVisibility(known ? View.VISIBLE : View.GONE);
        long rate = job.optLong("rate");
        int percent = known ? (int) Math.min(100, Math.max(0, done) * 100 / total) : 0;
        track.setProgress(percent);
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        String progress = java.text.NumberFormat.getPercentInstance(locale).format(percent / 100.0);
        boolean reconnecting = state.equals("downloading") && job.optInt("retryAttempt") > 0;
        String phase = state.equals("importing") ? tr("Добавляем в библиотеку…", "Adding to library…")
                : reconnecting ? tr("Восстанавливаем соединение…", "Reconnecting…") : tr("Скачивается…", "Downloading…");
        String eta = "";
        if (known && !reconnecting && total > done && rate > 0) {
            long seconds = 1 + (total - done - 1) / rate;
            String time = seconds < 60 ? java.text.NumberFormat.getIntegerInstance(locale).format(seconds) + tr(" с", " s")
                    : android.text.format.DateUtils.formatElapsedTime(seconds);
            eta = tr("Осталось ≈ ", "≈ ") + time + tr("", " left");
        }
        TextView value = card.findViewWithTag("download-percent");
        LinearLayout metrics = (LinearLayout) value.getParent();
        boolean sideBySide = known && getResources().getConfiguration().fontScale < 1.6f;
        TextView estimate = card.findViewWithTag("download-eta");
        int orientation = sideBySide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
        if (metrics.getOrientation() != orientation) {
            metrics.setOrientation(orientation);
            value.setLayoutParams(sideBySide ? weight() : match());
            estimate.setLayoutParams(sideBySide ? weight() : match());
            estimate.setGravity(sideBySide ? Gravity.END : Gravity.START);
            estimate.setPadding(sideBySide ? dp(8) : 0, 0, 0, sideBySide ? dp(2) : 0);
        }
        value.setTextSize(known ? 28 : 15);
        setDownloadText(value, known ? progress : phase);
        setDownloadText(estimate, known && reconnecting ? phase : eta);
        String bytes = downloadBytes(done);
        setDownloadText(card.findViewWithTag("download-status"), known ? bytes + tr(" из ", " of ") + downloadBytes(total) : bytes);
    }

    private void confirmRemoveDownload(String id, String name) {
        new ReaderDialogs(this, theme).setTitle(tr("Убрать загрузку?", "Remove download?"))
                .setMessage(name + "\n" + tr("Добавленная в библиотеку книга останется.", "The imported book will stay in your library."))
                .setNegativeButton(tr("Отмена", "Cancel"), null)
                .setPositiveButton(tr("Убрать загрузку", "Remove download"), (dialog, which) -> command("delete", id)).show();
    }

    private View downloadIcon(String kind, int size, int glyph, boolean accent) {
        FrameLayout tile = new FrameLayout(this);
        tile.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        tile.setBackground(shape(accent ? theme.selection() : theme.surfaceHigh(), 12));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        View icon = new View(this);
        icon.setBackground(new ReaderIcon(this, kind, accent ? theme.onSelection() : theme.muted()));
        tile.addView(icon, new FrameLayout.LayoutParams(dp(glyph), dp(glyph), Gravity.CENTER));
        return tile;
    }
    private TextView downloadText(String copy, int size, int color, boolean bold) {
        TextView value = text(copy, size, color);
        value.setIncludeFontPadding(false);
        if (bold) value.setTypeface(Typeface.DEFAULT_BOLD);
        return value;
    }
    private void setDownloadText(TextView view, String copy) {
        view.setVisibility(copy.isEmpty() ? View.GONE : View.VISIBLE);
        if (!copy.contentEquals(view.getText())) view.setText(copy);
    }
    private String downloadBytes(long value) { return android.text.format.Formatter.formatShortFileSize(this, Math.max(0, value)); }
    private String downloadFacts(String first, String second) {
        return first.isEmpty() ? second : second.isEmpty() ? first : first + " · " + second;
    }
    private void readDownload(JSONObject job) {
        String id = job.optString("book");
        if (prefs.getBoolean("deleted." + id, false)) {
            prefs.edit().remove("deleted." + id).apply();
            sendBroadcast(new Intent(getPackageName() + ".BOOKS_IMPORTED").setPackage(getPackageName()));
            render(); return;
        }
        if (getCallingActivity() == null) {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_READ_BOOK, id));
        } else setResult(RESULT_OK, new Intent().putExtra(EXTRA_READ_BOOK, id));
        finish();
    }
    private void command(String action, String id) {
        try { BookDownloadService.command(this, action, id); }
        catch (RuntimeException error) {
            String reason = switch (action) {
                case "cancel" -> tr("Не удалось отменить загрузку", "Could not cancel the download");
                case "delete" -> tr("Не удалось убрать загрузку", "Could not remove the download");
                default -> tr("Не удалось начать загрузку", "Could not start the download");
            };
            actionFailed(reason, () -> command(action, id));
        }
    }
    private void actionFailed(String reason, Runnable retry) {
        actionError.removeAllViews();
        TextView message = text(reason, 14, theme.error());
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        actionError.addView(message, weight());
        space(actionError);
        actionError.addView(textAction(tr("Повторить", "Retry"), "refresh", () -> {
            actionError.setVisibility(View.GONE);
            retry.run();
        }));
        actionError.setVisibility(View.VISIBLE);
    }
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
        Button cancelButton = control(tr("Отмена", "Cancel"), "close", false, this::cancel);
        cancelButton.setTag("catalog-cancel-loading");
        header.addView(cancelButton);
        panel.addView(header, match());
        gap(panel, 8);
        panel.addView(CatalogLoading.create(this, theme,
                tr("Загрузка результатов каталога", "Loading catalog results"), editions), match());
        scroll.addView(panel);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    private void empty(String title, String detail) {
        ScrollView scroll = new ScrollView(this); LinearLayout page = takeHeader(); LinearLayout panel = card();
        TextView heading = text(title, 22, theme.ink()); heading.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        panel.addView(heading); gap(panel, 4); panel.addView(text(detail, 14, theme.muted()));
        if (!currentUrl.isEmpty() || !failedUrl.isEmpty()) {
            gap(panel, 12);
            panel.addView(control(tr("Изменить запрос", "Change query"), "search", true, this::focusSearch),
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
        if (icon.isEmpty()) {
            button.setTextColor(theme.onSelection());
            button.setBackground(theme.tonalFeedback(shape(Color.TRANSPARENT, 14), getResources().getDisplayMetrics().density));
            return button;
        }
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
        if (accent && discovery && !downloads) button.setTypeface(Typeface.DEFAULT_BOLD);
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
