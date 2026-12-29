package com.mjreader;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import dev.mjbase.foundation.MjDimensions;
import com.mjreader.SettingsMenu.Section;
import dev.mjbase.foundation.MjSettingsViews;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

public class MainActivity extends Activity {
    private static final int CATALOG_REQUEST = 8;
    private static final int DEFAULT_WORD_SIZE = 48;
    private static boolean activityCreated;
    // Accessed on the UI thread and shared across Activity recreation.
    private static final Set<String> DELETING_BOOKS = new HashSet<>();
    private final ArrayList<Uri> pendingFiles = new ArrayList<>();
    private boolean libraryLoaded;
    private String pendingDownloadBook;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean checkingUpdate, updateTouchHeld, updateKeyHeld;
    private LinearLayout libraryUpdate;
    private final Runnable dailyUpdateOffer = this::offerUpdateIfIdle;
    private final SharedPreferences.OnSharedPreferenceChangeListener updateChanges = (prefs, key) -> {
        if ("release".equals(key) || "verified".equals(key) || "download".equals(key)) {
            queueUpdateOffer();
            if (!isDestroyed() && this.current == null && !this.settingsOpen && libraryUpdate != null) refreshLibraryUpdate();
            if (!isDestroyed() && this.settingsMenu != null) this.settingsMenu.refresh(Section.UPDATES);
        }
    };
    private ReadingPace readingPace = new ReadingPace(0, 0);
    private final Runnable sampleScrollPace = () -> {
        if (measureReadingAdvance(false)) updateTextProgress();
    };
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final BroadcastReceiver downloadedBooks = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            worker.execute(() -> {
                try {
                    List<Books.Book> loaded = store.list();
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        books = loaded;
                        if (libraryLoaded && current == null && !settingsOpen) library();
                    });
                } catch (Exception error) { android.util.Log.e("MJReader", "Refresh downloaded books", error); }
            });
        }
    };
    private SharedPreferences prefs;
    private Books store;
    private List<Books.Book> books = new ArrayList<>();
    private Books.Book current;
    private ReadingText reading;
    private ReaderOptions options;
    private LinearLayout root, header, footer;
    private ReadingSelection readingSelection;
    private ReaderTranslation.Engine translationEngine = ReaderTranslation::translate;
    private int readerAccessibility;
    private StartupBanner startup;
    private BookTransition bookTransition;
    private ThemeTransition themeTransition;
    private android.animation.ValueAnimator controlsAnimation;
    private ListView libraryList;
    private boolean homeSelected = true;
    private LinearLayout resumeSection, featuredSection, libraryCategories;
    private List<OpenLibrary.Work> featuredBooks;
    private boolean featuredLoading, featuredFailed;
    private final CatalogCovers discoveryCovers = new CatalogCovers();
    private final ExecutorService discoveryWorker = Executors.newSingleThreadExecutor();
    private BookAdapter adapter;
    private EditText librarySearch;
    private LibraryNotice libraryNotice;
    private LinearLayout librarySearchBar;
    private String pendingUndo;
    private long undoDeadline;
    private String query = "", filter = "all", collectionFilter = "";
    private String reimportId;
    private int sort, libraryRow, position, anchor, speed, countdown;
    private int libraryBookIndex = -1, libraryOffset;
    private boolean grid, focus, playing, restoring, fullscreen, importing;
    private static volatile boolean batchRunning;
    private static java.lang.ref.WeakReference<MainActivity> active = new java.lang.ref.WeakReference<>(null);
    private ScrollView textScroll;
    private ReaderPages pageReader;
    private AlertDialog notePopup;
    private int pictureRequest, restoreRequest;
    private TextView body, counter, chapterLabel, importStatus;
    private TextView focusChapter, focusPercent, focusSpeed;
    private ProgressBar focusMeter;
    private int focusChapterStart;
    private FocusView focusView;
    private Button play, focusSlower, focusFaster, previousPageButton, nextPageButton;
    private SeekBar progress;
    private ProgressBar textProgress;
    private int renderVersion, textStart, textEnd;
    private static final int UPDATE_SETTINGS_REQUEST = 9;
    private SettingsMenu settingsMenu;
    private ScrollView settingsIndex;
    private int rsvpScrollY;
    private Runnable stopSettingsTrial;
    private Section settingsSection = Section.TEXT;
    private boolean settingsOpen, restoreSettings;
    private boolean settingsOverview, settingsFromOverview;
    private ScrollView settingsScroll;
    private int settingsY, settingsOverviewY;
    private final Map<String, List<WeakReference<ImageView>>> pendingCovers = new HashMap<>();
    private final LinkedHashMap<String, Bitmap> covers = new LinkedHashMap<>(16, .75f, true);
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!playing || reading == null) return;
            if (countdown > 0) {
                countdown--;
                updateFocus();
                handler.postDelayed(this, countdown > 0 ? 700 : wordDelay());
                return;
            }
            if (position >= reading.words.size() - 1) {
                pause();
                prefs.edit().putString(key(current, "status"), "done").apply();
                updateFocus();
                return;
            }
            position++;
            anchor = reading.offsets.get(position);
            updateFocus();
            handler.postDelayed(this, wordDelay());
        }
    };

    @Override public void onCreate(Bundle state) {
        setTheme(R.style.AppTheme);
        super.onCreate(state);
        boolean firstActivity = !activityCreated;
        activityCreated = true;
        active = new java.lang.ref.WeakReference<>(this);
        importing = batchRunning;
        prefs = getSharedPreferences("reader", MODE_PRIVATE);
        SharedPreferences updates = AppUpdates.prefs(this);
        updates.registerOnSharedPreferenceChangeListener(updateChanges);
        UpdateBackground.schedule(this, updates.getBoolean("automatic", true));
        loadReadingPace();
        store = new Books(this);
        IntentFilter downloadsFilter = new IntentFilter(getPackageName() + ".BOOKS_IMPORTED");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(downloadedBooks, downloadsFilter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(downloadedBooks, downloadsFilter);
        options = ReaderOptions.load(prefs, null);
        grid = prefs.getBoolean("grid", true);
        sort = prefs.getInt("sort", 0);
        homeSelected = !getIntent().getBooleanExtra(CatalogActivity.EXTRA_LIBRARY, false);
        if (state != null) {
            homeSelected = state.getBoolean("homeSelected", homeSelected);
            ArrayList<Uri> pending = state.getParcelableArrayList("pendingFiles");
            if (pending != null) pendingFiles.addAll(pending);
            reimportId = state.getString("reimportId");
            query = state.getString("query", "");
            filter = state.getString("filter", "all");
            if (filter.equals("favorite")) filter = "all";
            collectionFilter = state.getString("collection", "");
            pendingUndo = state.getString("undoBook");
            undoDeadline = state.getLong("undoDeadline");
            libraryRow = state.getInt("libraryRow");
            libraryBookIndex = state.getInt("libraryBookIndex", -1);
            libraryOffset = state.getInt("libraryOffset");
            fullscreen = state.getBoolean("fullscreen");
            restoreSettings = state.getBoolean("settingsOpen");
            settingsSection = Section.valueOf(state.getString("settingsSection", Section.TEXT.name()));
            settingsOverview = state.getBoolean("settingsOverview");
            settingsFromOverview = state.getBoolean("settingsFromOverview");
            settingsY = state.getInt("settingsY");
            rsvpScrollY = state.getInt("rsvpScrollY");
            settingsOverviewY = state.getInt("settingsOverviewY");
            pendingDownloadBook = state.getString("downloadBook");
        }
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::back);
        Intent launch = getIntent();
        if (state == null && launch != null) pendingDownloadBook = launch.getStringExtra(CatalogActivity.EXTRA_READ_BOOK);
        if (state == null) receiveFile(launch);
        if (firstActivity && state == null && launch != null && Intent.ACTION_MAIN.equals(launch.getAction())
                && launch.hasCategory(Intent.CATEGORY_LAUNCHER) && pendingDownloadBook == null
                && !launch.hasExtra(CatalogActivity.EXTRA_SETTINGS) && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            StartupBanner banner = new StartupBanner(this);
            startup = banner;
            banner.setWaitingForLibrary(() -> {
                if (startup == banner && !libraryLoaded && !isDestroyed() && !isFinishing()) {
                    dismissStartup();
                    showLibraryLoading();
                }
            });
            setContentView(banner);
            if (Build.VERSION.SDK_INT >= 31) getSplashScreen().setOnExitAnimationListener(systemSplash -> {
                if (startup == banner && android.animation.ValueAnimator.areAnimatorsEnabled())
                    banner.handoffSystemSplash(systemSplash, systemSplash::remove);
                else {
                    systemSplash.remove();
                    banner.startEntrance();
                }
            });
        } else showLibraryLoading();
        worker.execute(() -> {
            try {
                List<Books.Book> loaded = store.list();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    books = loaded;
                    finishLibraryLoading(state);
                    revealStartup();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    if (startup != null) {
                        dismissStartup();
                        showLibraryLoading();
                    }
                    message(tr("Ошибка загрузки", "Loading failed"), e.toString());
                });
            }
        });
    }
    private void revealStartup() {
        StartupBanner banner = startup;
        if (banner == null || isFinishing()) return;
        banner.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (startup == banner && !isFinishing() && (root == null || !root.isLaidOut())) return true;
                banner.getViewTreeObserver().removeOnPreDrawListener(this);
                if (startup == banner && !isFinishing()) banner.reveal(() -> {
                    dismissStartup();
                    if (!isFinishing() && current == null && !settingsOpen) automaticUpdates();
                });
                return true;
            }
        });
    }
    private void dismissStartup() {
        StartupBanner banner = startup;
        startup = null;
        if (Build.VERSION.SDK_INT >= 31) getSplashScreen().clearOnExitAnimationListener();
        if (banner.getParent() instanceof ViewGroup host) host.removeView(banner);
        if (root != null) {
            root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            root.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
            applySystemBarAppearance();
            root.requestApplyInsets();
        }
    }
    private void showLibraryLoading() {
        shell();
        loadingScreen(tr("Ваша библиотека", "Your library"), getString(R.string.loading_books));
    }
    private void finishLibraryLoading(Bundle state) {
        if (isDestroyed() || isFinishing()) return;
        libraryLoaded = true;
        if (!pendingFiles.isEmpty() && !importing) { openPendingFile(); return; }
        if (pendingDownloadBook != null) {
            refreshCatalog(pendingDownloadBook);
            return;
        }
        String id = state == null ? null : state.getString("book");
        for (Books.Book book : books) if (book.id().equals(id)) {
            open(book, state.getBoolean("focus"));
            return;
        }
        if (restoreSettings) restoreSettingsPage();
        else if (state == null && getIntent().getBooleanExtra(CatalogActivity.EXTRA_SETTINGS, false)) settingsOverview();
        else library();
        if (state == null && getIntent().hasExtra(CatalogActivity.EXTRA_SETTINGS)) arriveFromCatalog(getIntent());
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String download = intent.getStringExtra(CatalogActivity.EXTRA_READ_BOOK);
        if (download != null) {
            pendingDownloadBook = download;
            if (libraryLoaded) refreshCatalog(download);
            return;
        }
        if (intent.hasExtra(CatalogActivity.EXTRA_SETTINGS) && libraryLoaded) {
            homeSelected = !intent.getBooleanExtra(CatalogActivity.EXTRA_LIBRARY, false);
            library();
            if (intent.getBooleanExtra(CatalogActivity.EXTRA_SETTINGS, false)) settingsOverview();
            arriveFromCatalog(intent);
            return;
        }
        receiveFile(intent);
    }
    private void receiveFile(Intent intent) {
        if (intent == null) return;
        Uri uri = Intent.ACTION_VIEW.equals(intent.getAction()) ? intent.getData()
                : Intent.ACTION_SEND.equals(intent.getAction()) ? intent.getParcelableExtra(Intent.EXTRA_STREAM) : null;
        if (uri == null || !"content".equals(uri.getScheme())) return;
        if (!pendingFiles.contains(uri)) pendingFiles.add(uri);
        // Consume the launch action; recreation restores the pending queue instead.
        setIntent(new Intent(this, MainActivity.class).setAction(Intent.ACTION_MAIN));
        if (startup != null) {
            dismissStartup();
            if (!libraryLoaded) showLibraryLoading();
        }
        openPendingFile();
    }
    private void openPendingFile() {
        if (!libraryLoaded || importing || pendingFiles.isEmpty()) return;
        pause(); save();
        importUris(Collections.singletonList(pendingFiles.remove(0)), null, true);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        save();
        if (current != null) {
            state.putString("book", current.id());
            state.putBoolean("focus", focus);
        }
        state.putParcelableArrayList("pendingFiles", pendingFiles);
        state.putString("reimportId", reimportId);
        state.putString("downloadBook", pendingDownloadBook);
        state.putString("query", query);
        state.putBoolean("homeSelected", homeSelected);
        state.putString("filter", filter);
        state.putString("collection", collectionFilter);
        state.putString("undoBook", libraryNotice == null ? pendingUndo : libraryNotice.undoId());
        state.putLong("undoDeadline", libraryNotice == null ? undoDeadline : libraryNotice.deadline());
        state.putInt("libraryRow", libraryRow);
        state.putInt("libraryBookIndex", libraryBookIndex);
        state.putInt("libraryOffset", libraryOffset);
        state.putBoolean("fullscreen", fullscreen);
        state.putBoolean("settingsOpen", settingsOpen);
        state.putString("settingsSection", settingsSection.name());
        state.putBoolean("settingsOverview", settingsOverview);
        state.putBoolean("settingsFromOverview", settingsFromOverview);
        if (settingsOpen) rememberSettingsScroll();
        state.putInt("rsvpScrollY", rsvpScrollY);
        state.putInt("settingsY", settingsY);
        state.putInt("settingsOverviewY", settingsOverviewY);
        super.onSaveInstanceState(state);
    }
    @Override protected void onPause() {
        if (stopSettingsTrial != null) stopSettingsTrial.run();
        handler.removeCallbacks(dailyUpdateOffer);
        rebaseReadingPace(false);
        stopBookTransition();
        stopThemeTransition();
        if (notePopup != null) notePopup.dismiss();
        pause();
        super.onPause();
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && prefs != null) loadReadingPace();
        if (!focused) updateTouchHeld = updateKeyHeld = false;
        queueUpdateOffer();
        rebaseReadingPace(focused && (pageReader != null ? pageReader.ready() : textScroll != null && !restoring));
    }
    @Override protected void onDestroy() {
        closeReadingSelection();
        AppUpdates.prefs(this).unregisterOnSharedPreferenceChangeListener(updateChanges);
        unregisterReceiver(downloadedBooks);
        handler.removeCallbacksAndMessages(null);
        worker.shutdown();
        discoveryWorker.shutdownNow();
        discoveryCovers.close();
        if (active.get() == this) {
            if (isFinishing()) CatalogActivity.clearSession();
            active.clear();
        }
        super.onDestroy();
    }
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { back(); }
    private void back() {
        if (readingSelection != null) { closeReadingSelection(); return; }
        if (settingsOpen) {
            if (!settingsOverview && settingsSection == Section.PAUSES) {
                rememberSettingsScroll();
                showSection(Section.RSVP, rsvpScrollY);
            } else if (settingsFromOverview && settingsIndex == null) {
                Section from = settingsSection;
                boolean keyboard = !settingsScroll.isInTouchMode();
                settingsOverview = true;
                settingsFromOverview = false;
                settingsY = 0;
                restoreSettingsPage();
                View link = settingsIndex.findViewWithTag(from);
                if (link != null && keyboard) link.post(() -> {
                    if (link.isAttachedToWindow() && !link.isInTouchMode()) link.requestFocus();
                });
                ReaderNavigation.enter(settingsIndex);
            } else closeSettings();
            return;
        }
        if (current != null && reading != null && focus) { returnToText(); return; }
        if (fullscreen) { setFullscreen(false); return; }
        if (current != null) leaveBook();
        else if (libraryLoaded && !homeSelected) {
            if (!filter.equals("all")) showShelf("all");
            else finish();
        }
        else finish();
    }
    private String tr(String ru, String en) { return getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? ru : en; }
    private String key(Books.Book book, String field) { return field + "." + book.id(); }
    private String title(Books.Book book) { return prefs.getString(key(book, "title"), book.title()); }
    private String author(Books.Book book) { return prefs.getString(key(book, "author"), book.author()); }
    private void save() {
        if (current == null || reading == null) return;
        prefs.edit().putInt(current.id(), position).putInt(key(current, "anchor"), anchor)
                .putInt(key(current, "chapterWordsLeft"), chapterWordsLeft())
                .putString("last", current.id()).apply();
    }
    private void pause() {
        playing = false;
        countdown = 0;
        handler.removeCallbacks(tick);
        if (play != null) playbackLabel(R.string.start);
        applyWindow();
        save();
    }
    private void applyWindow() {
        if (options == null) return;
        int orientation = current != null && options.flag("lockRotation", false)
                ? ActivityInfo.SCREEN_ORIENTATION_LOCKED : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        if (getRequestedOrientation() != orientation) setRequestedOrientation(orientation);
        if (current != null && (playing || options.flag("awake", false)))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        int brightness = current == null ? 0 : options.number("brightness", 0);
        attributes.screenBrightness = brightness == 0 ? -1 : Math.max(.05f, brightness / 100f);
        getWindow().setAttributes(attributes);
    }
    private void shell() { shell(false); }
    private void shell(boolean movingBook) {
        if (stopSettingsTrial != null) {
            stopSettingsTrial.run();
            stopSettingsTrial = null;
        }
        if (!settingsOpen) {
            settingsIndex = settingsScroll = null;
            settingsMenu = null;
        }
        closeReadingSelection();
        rebaseReadingPace(false);
        if (themeTransition != null && !themeTransition.preparing()) stopThemeTransition();
        if (!movingBook) stopBookTransition();
        if (notePopup != null) notePopup.dismiss();
        if (libraryNotice != null) {
            if (!settingsOpen && current == null) {
                pendingUndo = libraryNotice.undoId();
                undoDeadline = libraryNotice.deadline();
            }
            libraryNotice.dismiss();
            libraryNotice = null;
        }
        renderVersion++;
        if (root != null) {
            cancelControlsAnimation();
            root.animate().cancel();
        }
        getWindow().setBackgroundDrawable(new ColorDrawable(options.background()));
        LinearLayout previous = root;
        root = column();
        View observed = root;
        ReaderOptions.observeWindow(root, () -> {
            if (isDestroyed() || root != observed) return;
            if (settingsOpen) {
                rememberSettingsScroll();
                restoreSettingsPage();
            } else if (current != null && reading != null) reader();
            else if (current == null && shelfViewport() != null && shelfViewport().isAttachedToWindow()) library();
            else root.requestApplyInsets();
        });
        root.setBackgroundColor(options.background());
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (view != root) return insets;
            int width = getResources().getConfiguration().screenWidthDp;
            boolean navigationDock = view.findViewWithTag(ReaderNavigation.TAG) != null;
            int limit = navigationDock || settingsOpen && (SettingsMenu.split(this) || getResources().getConfiguration().screenHeightDp < 500) ? ReaderNavigation.MAX_WIDTH
                    : settingsOpen || (current != null && (focus || !options.flag("pages", false))) ? 700 : 1200;
            int gutter = navigationDock ? ReaderNavigation.shellGutter(this)
                    : Math.max(width >= 600 ? 24 : focus && !settingsOpen ? 20 : 16, (width - limit) / 2);
            boolean reader = current != null && !settingsOpen;
            int bottom = reader ? insets.getStableInsetBottom() : insets.getSystemWindowInsetBottom();
            view.setPadding(dp(gutter) + (reader ? insets.getStableInsetLeft() : insets.getSystemWindowInsetLeft()),
                    dp(8) + (reader ? insets.getStableInsetTop() : insets.getSystemWindowInsetTop()),
                    dp(gutter) + (reader ? insets.getStableInsetRight() : insets.getSystemWindowInsetRight()),
                    navigationDock ? ReaderNavigation.imeBottom(insets)
                            : reader && !focus ? ReaderNavigation.bottomPadding(this, bottom) : dp(8) + bottom);
            ReaderNavigation.updateInsets(view, insets);
            return insets;
        });
        if (startup == null) {
            if (movingBook && bookTransition != null) bookTransition.attach(root);
            else if (themeTransition != null) themeTransition.attach(root);
            else setContentView(root);
            applySystemBarAppearance();
        } else {
            ViewGroup host = (ViewGroup) startup.getParent();
            if (previous != null) host.removeView(previous);
            root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            root.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            host.addView(root, 0, new FrameLayout.LayoutParams(-1, -1));
        }
        root.requestApplyInsets();
        applyWindow();
    }
    private void applySystemBarAppearance() {
        int flags = options.light() ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0;
        if (Build.VERSION.SDK_INT >= 27 && options.light()) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if (current != null && !settingsOpen) flags |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }
    private void loadingScreen(String title, String detail) {
        LinearLayout content = column();
        content.setGravity(Gravity.CENTER);
        TextView heading = label(title, 24, options.ink());
        heading.setGravity(Gravity.CENTER);
        content.addView(heading);
        gap(content, 8);
        TextView status = label(detail, 14, options.muted());
        status.setGravity(Gravity.CENTER);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status);
        gap(content, 20);
        ReaderSkeleton skeleton = new ReaderSkeleton(this, options,
                current == null ? ReaderSkeleton.Layout.BOOK : ReaderSkeleton.Layout.TEXT);
        skeleton.setTag("reader-loading-skeleton");
        content.addView(skeleton, new LinearLayout.LayoutParams(dp(220), dp(76)));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    private void automaticUpdates() {
        queueUpdateOffer();
        if (checkingUpdate || !AppUpdates.automaticDue(this, System.currentTimeMillis())) return;
        checkingUpdate = true;
        Context context = getApplicationContext();
        AppUpdates.WORKER.execute(() -> {
            try {
                if (AppUpdates.prefs(context).getLong("download", -1) < 0) AppUpdates.check(context);
            } catch (Exception ignored) {
                // A failed automatic check must never interrupt reading.
            } finally {
                runOnUiThread(() -> {
                    checkingUpdate = false;
                    queueUpdateOffer();
                });
            }
        });
    }
    private boolean canOfferUpdate() {
        return libraryLoaded && current == null && !settingsOpen && startup == null && !importing
                && !isDestroyed() && !isFinishing() && hasWindowFocus()
                && (libraryNotice == null || libraryNotice.undoId() == null)
                && !checkingUpdate && !updateTouchHeld && !updateKeyHeld
                && AppUpdates.prefs(this).getBoolean("automatic", true)
                && (root == null || root.getRootWindowInsets() == null
                    || Build.VERSION.SDK_INT < 30 || !root.getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
    }
    private void queueUpdateOffer() {
        handler.removeCallbacks(dailyUpdateOffer);
        if (canOfferUpdate()) handler.postDelayed(dailyUpdateOffer, 3000);
    }
    private void offerUpdateIfIdle() {
        if (!canOfferUpdate()) return;
        SharedPreferences updates = AppUpdates.prefs(this);
        AppUpdates.Release release = AppUpdates.available(this);
        long id = updates.getLong("download", -1);
        long lastOffer = updates.getLong("lastDailyOffer", 0);
        long now = System.currentTimeMillis();
        if (release == null || id >= 0 && updates.getLong("verified", -1) != id
                || lastOffer <= now && now - lastOffer < 24L * 60 * 60 * 1000) return;
        try {
            Intent offer = UpdateActivity.offer(this, release);
            updates.edit().putLong("lastDailyOffer", now).apply();
            showUpdateOffer(release.version(), offer);
        } catch (org.json.JSONException ignored) { /* Invalid release metadata cannot be offered. */ }
    }
    AlertDialog showUpdateOffer(String version, Intent offer) {
        return dialogs().setTitle(tr("Обновить MJReader", "Update MJReader"))
                .setMessage(tr("Доступна версия %s. Android попросит подтвердить установку.",
                        "Version %s is available. Android will ask you to confirm installation.").replace("%s", version))
                .setNegativeButton(tr("Позже", "Later"), (d, w) -> {})
                .setProminentAction()
                .setPositiveButton(tr("Обновить", "Update"), (d, w) -> startActivity(offer)).show();
    }
    private void leaveBook() {
        stopBookTransition();
        if (reading != null && startup == null)
            bookTransition = BookTransition.start(root, false, () -> bookTransition = null);
        library(bookTransition != null);
    }
    private void library() { library(false); }
    private void library(boolean closingBook) {
        settingsOpen = false;
        settingsOverview = settingsFromOverview = false;
        pause();
        current = null;
        if (startup == null) automaticUpdates();
        boolean trash = filter.equals("trash");
        reading = null;
        fullscreen = false;
        options = ReaderOptions.load(prefs, null);
        textScroll = null;
        pageReader = null;
        body = null;
        shell(closingBook);
        LinearLayout mast = row();
        TextView brand = label("", 26, options.ink());
        brand.setTag("library-heading");
        SpannableString wordmark = new SpannableString(filter.equals("trash") ? filterLabel() : getString(R.string.startup_title));
        if (!filter.equals("trash")) wordmark.setSpan(new android.text.style.ForegroundColorSpan(options.brand()), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brand.setText(wordmark);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) brand.setAccessibilityHeading(true);
        if (filter.equals("trash")) {
            mast.addView(readerAction("back", tr("Назад", "Back"), () -> showShelf("all")),
                    new LinearLayout.LayoutParams(dp(48), dp(48)));
            space(mast);
        }
        mast.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        if (!filter.equals("trash")) {
            Button add = readerAction("plus", getString(R.string.add_book), this::pickBooks);
            add.setEnabled(!importing);
            mast.addView(add, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        root.addView(mast);
        gap(root, 10);
        librarySearch = field(query);
        librarySearch.setHint(tr("Название или автор", "Title or author"));
        librarySearch.setContentDescription(tr("Поиск по полке: название или автор", "Search shelf by title or author"));
        librarySearch.setSingleLine(true);
        librarySearch.setMinHeight(dp(52));
        librarySearch.setTextSize(14);
        librarySearch.setBackgroundColor(Color.TRANSPARENT);
        librarySearch.setOnClickListener(v -> {
            librarySearch.requestFocus();
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .showSoftInput(librarySearch, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
        librarySearch.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, "search", options.muted()), null, null, null);
        librarySearch.setCompoundDrawablePadding(dp(12));
        LinearLayout searchField = row();
        GradientDrawable searchSurface = shape(options.surface(), 28);
        searchSurface.setStroke(dp(1), options.outline());
        searchField.setBackground(searchSurface);
        librarySearch.setOnFocusChangeListener((view, focused) -> searchSurface.setStroke(dp(focused ? 2 : 1),
                focused ? options.accent() : options.outline()));
        searchField.addView(librarySearch, weight());
        Button clear = ReaderNavigation.readingItem(this, options, tr("Сбросить поиск", "Clear search"),
                "close", () -> {
                    librarySearch.requestFocus();
                    librarySearch.setText("");
                });
        clear.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        clearParams.setMarginEnd(dp(4));
        searchField.addView(clear, clearParams);
        librarySearchBar = row();
        librarySearchBar.addView(searchField, weight());
        if (!trash) {
            space(librarySearchBar);
            librarySearchBar.addView(readerAction("sort", tr("Вид и порядок", "View & sort"), this::sortDialog),
                    new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        librarySearchBar.setPadding(0, 0, 0, dp(12));
        root.addView(librarySearchBar, matchWrap());

        resumeSection = column();
        resumeSection.setTag("resume-section");
        resumeSection.setPadding(0, dp(4), 0, dp(16));
        refreshResume();
        libraryList = new ListView(this);
        libraryList.setDivider(null);
        libraryList.setSelector(new ColorDrawable(Color.TRANSPARENT));
        libraryList.setCacheColorHint(Color.TRANSPARENT);
        libraryList.setItemsCanFocus(true);
        libraryList.setClipToPadding(false);
        if (trash) {
            librarySearchBar.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
            libraryList.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
                if (view != libraryList || !query.isEmpty() || adapter.visible.size() <= 1) return;
                if (libraryList.canScrollVertically(1) || libraryList.canScrollVertically(-1))
                    librarySearchBar.setVisibility(View.VISIBLE);
            });
        }
        libraryCategories = row();
        if (!trash) addLibraryHeader();
        LinearLayout libraryFooter = column();
        libraryUpdate = column();
        featuredSection = column();
        libraryFooter.addView(libraryUpdate, matchWrap());
        libraryFooter.addView(featuredSection, matchWrap());
        if (!trash) libraryList.addFooterView(libraryFooter, null, false);
        refreshLibraryUpdate();
        renderFeatured();
        adapter = new BookAdapter();
        libraryList.setAdapter(adapter);
        LinearLayout body = column();
        libraryNotice = new LibraryNotice(libraryList, options, tr("Отменить", "Undo"), id ->
                books.stream().filter(book -> book.id().equals(id)).findFirst().ifPresent(this::restoreBook));
        body.addView(libraryNotice, new LinearLayout.LayoutParams(-1, 0, 1));
        if (pendingUndo != null && !trash && prefs.getBoolean("deleted." + pendingUndo, false))
            books.stream().filter(book -> book.id().equals(pendingUndo)).findFirst()
                    .ifPresent(book -> showUndo(book, undoDeadline));
        pendingUndo = null;
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        librarySearch.addTextChangedListener(watcher(() -> {
            query = librarySearch.getText().toString();
            clear.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
            updateResumeVisibility();
            updateLibraryCategories();
            renderFeatured();
            requestFeatured();
            refreshLibraryUpdate();
            libraryRow = 0;
            libraryBookIndex = -1; libraryOffset = 0;
            adapter.refresh();
            libraryList.setSelection(0);
        }));
        adapter.refresh();
        ListView list = libraryList;
        int headers = list.getHeaderViewsCount();
        int targetRow = libraryBookIndex < 0 ? 0 : libraryBookIndex / adapter.columns() + headers;
        list.setSelectionFromTop(targetRow, libraryOffset);
        list.post(() -> list.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int state) { }
            public void onScroll(AbsListView view, int first, int visible, int total) {
                if (list != libraryList || !list.isAttachedToWindow() || list.getChildCount() == 0) return;
                libraryRow = first;
                libraryBookIndex = first < headers ? -1 : Math.min(first - headers, Math.max(0, adapter.getCount() - 1)) * adapter.columns();
                libraryOffset = list.getChildAt(0).getTop();
            }
        }));
        importStatus = null;
        if (importing) {
            LinearLayout status = column();
            importStatus = label(tr("Обрабатываем файлы…", "Processing files…"), 14, options.muted());
            importStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            status.addView(importStatus, matchWrap());
            gap(status, 6); ReaderSkeleton.add(status, options, ReaderSkeleton.Layout.TRACK, 4);
            body.addView(status, matchWrap()); gap(body, 8);
        }
        if (!filter.equals("trash"))
            ReaderNavigation.add(root, body, importing ? body : libraryList, options, ReaderNavigation.Tab.HOME, this::navigate);
        else {
            int gutter = Math.max(20, (getResources().getConfiguration().screenWidthDp - ReaderNavigation.MAX_WIDTH) / 2);
            root.setPadding(dp(gutter), root.getPaddingTop(), dp(gutter), root.getPaddingBottom());
        }
        requestFeatured();
    }
    private void addLibraryHeader() {
        LinearLayout libraryHeader = column();
        libraryHeader.setPadding(0, 0, 0, dp(16));
        libraryHeader.addView(resumeSection, matchWrap());
        LinearLayout shelfHeading = row();
        TextView shelfTitle = label(filter.equals("all") ? getString(R.string.my_library) : filterLabel(), 22, options.ink());
        shelfTitle.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) shelfTitle.setAccessibilityHeading(true);
        shelfHeading.addView(shelfTitle, weight());
        space(shelfHeading);
        int shelfAccent = options.accent();
        Button shelfButton = button(tr("Полки", "Shelves"), shelfAccent, Color.TRANSPARENT, 12, this::filterDialog);
        shelfButton.setBackground(options.tonalFeedback(shape(Color.TRANSPARENT, 12), getResources().getDisplayMetrics().density));
        shelfButton.setTextSize(13);
        shelfButton.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        shelfButton.setLetterSpacing(0);
        shelfButton.setMinWidth(dp(98));
        shelfButton.setPaddingRelative(dp(8), dp(8), dp(8), dp(8));
        shelfButton.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ReaderIcon chevron = new ReaderIcon(this, "down", shelfAccent);
        chevron.setBounds(0, 0, dp(16), dp(16));
        shelfButton.setCompoundDrawablesRelative(null, null, chevron, null);
        shelfButton.setCompoundDrawablePadding(dp(4));
        shelfButton.setTag("library-shelf");
        shelfHeading.addView(shelfButton, new LinearLayout.LayoutParams(-2, -2));
        libraryHeader.addView(shelfHeading, matchWrap());
        libraryCategories.addView(libraryCategory(filterLabel("all"), "library", () -> showShelf("all")), new LinearLayout.LayoutParams(-2, -2));
        space(libraryCategories);
        libraryCategories.addView(libraryCategory(filterLabel("reading"), "book", () -> showShelf("reading")), new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams categoryPlacement = matchWrap();
        categoryPlacement.topMargin = dp(8);
        libraryHeader.addView(libraryCategories, categoryPlacement);
        updateLibraryCategories();
        libraryList.addHeaderView(libraryHeader, null, false);
    }
    private void showUndo(Books.Book book, long deadline) {
        libraryNotice.show(tr("Книга в корзине", "Book moved to Trash"), title(book), book.id(), deadline);
    }
    private View shelfViewport() { return libraryList; }
    private void updateLibraryCategories() {
        libraryCategories.setVisibility((filter.equals("all") || filter.equals("reading")) && query.isBlank() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < libraryCategories.getChildCount(); i++) {
            if (libraryCategories.getChildAt(i) instanceof Button chip) {
                boolean selected = i == (filter.equals("reading") ? 2 : 0);
                chip.setSelected(selected);
                chip.setTextColor(selected ? options.onSelection() : options.muted());
                chip.setBackground(options.tonalFeedback(shape(selected ? options.selection() : options.surface(), 12),
                        getResources().getDisplayMetrics().density));
                chip.setCompoundDrawablesRelative(null, null, null, null);
            }
        }
    }
    private boolean showFeatured() { return filter.equals("all") && query.isBlank(); }
    private void requestFeatured() {
        if (!showFeatured() || featuredBooks != null || featuredLoading || featuredFailed) return;
        featuredLoading = true;
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        discoveryWorker.execute(() -> {
            List<OpenLibrary.Work> result = null;
            try { result = OpenLibrary.recommendations(prefs, OpenLibrary.Topic.ADVENTURE, locale); }
            catch (Exception ignored) { /* The personal library stays usable offline. */ }
            List<OpenLibrary.Work> loaded = result;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                featuredLoading = false;
                featuredFailed = loaded == null;
                featuredBooks = loaded;
                if (current == null && !settingsOpen && featuredSection != null && featuredSection.isAttachedToWindow()) renderFeatured();
            });
        });
    }
    private void renderFeatured() {
        featuredSection.removeAllViews();
        if (!showFeatured()) return;
        gap(featuredSection, 20);
        TextView title = label(tr("Топ книг", "Featured books"), 21, options.ink());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        featuredSection.addView(title);
        gap(featuredSection, 6);
        if (featuredBooks == null && !featuredFailed) {
            ReaderSkeleton.add(featuredSection, options, ReaderSkeleton.Layout.SHELF, 170);
            gap(featuredSection, 12);
            return;
        }
        if (featuredBooks == null || featuredBooks.isEmpty()) {
            Button action = libraryCategory(tr("Найти книги", "Find books"), "globe", () -> showCatalog(false, null));
            featuredSection.addView(action, matchWrap());
            gap(featuredSection, 12);
            return;
        }
        boolean stacked = getResources().getConfiguration().fontScale >= 1.6f;
        LinearLayout booksRow = stacked ? column() : row();
        booksRow.setGravity(Gravity.TOP);
        int width = Math.min(140, Math.max(64, (libraryWidth() - 16) / 3));
        for (OpenLibrary.Work work : featuredBooks.subList(0, Math.min(3, featuredBooks.size()))) {
            if (booksRow.getChildCount() > 0) { if (stacked) gap(booksRow, 8); else space(booksRow); }
            LinearLayout tile = stacked ? row() : column();
            tile.setMinimumHeight(dp(48));
            tile.setFocusable(true);
            tile.setOnClickListener(v -> startCatalog(false, work, null));
            tile.setContentDescription(work.title() + ", " + work.author());
            View art = discoveryCovers.artwork(this, options, work.coverUrl(),
                    new CoverArt(stacked ? work.title() : "", work.key().hashCode()));
            int coverWidth = stacked ? 48 : width;
            tile.addView(art, new LinearLayout.LayoutParams(dp(coverWidth), dp(coverWidth * 3 / 2)));
            LinearLayout text = column();
            if (stacked) space(tile); else gap(tile, 5);
            TextView name = label(work.title(), 14, options.ink());
            name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END);
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            text.addView(name);
            TextView author = label(work.author(), 12, options.muted());
            author.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            text.addView(author);
            tile.addView(text, stacked ? weight() : matchWrap());
            booksRow.addView(tile, stacked ? matchWrap() : new LinearLayout.LayoutParams(dp(width), -2));
        }
        featuredSection.addView(booksRow, matchWrap());
        gap(featuredSection, 16);
    }
    private Button libraryCategory(String title, String icon, Runnable action) {
        Button item = button(title, false, action);
        item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        item.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, icon, options.accent()), null, null, null);
        return item;
    }
    private void refreshLibraryUpdate() {
        AppUpdates.Release update = filter.equals("all") && query.isBlank() ? AppUpdates.available(this) : null;
        libraryUpdate.removeAllViews();
        if (update == null) return;
        gap(libraryUpdate, 12);
        LinearLayout card = row();
        card.setPadding(dp(20), dp(16), dp(20), dp(16));
        card.setBackground(options.feature(getResources().getDisplayMetrics().density, 16));
        ImageView symbol = new ImageView(this);
        symbol.setImageDrawable(new ReaderIcon(this, "update", options.accent()));
        symbol.setScaleType(ImageView.ScaleType.CENTER);
        symbol.setBackground(shape(options.selection(), 16));
        symbol.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(symbol, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout identity = column();
        identity.setPaddingRelative(dp(16), 0, 0, 0);
        TextView title = label(tr("Доступно обновление", "Update available"), 20, options.ink());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        identity.addView(title);
        identity.addView(label(updateBuild(update.version(), update.versionCode()), 14, options.muted()));
        card.addView(identity, weight());
        libraryUpdate.addView(card, matchWrap());
        gap(libraryUpdate, 12);
        SharedPreferences updates = AppUpdates.prefs(this);
        long id = updates.getLong("download", -1);
        boolean ready = id >= 0 && updates.getLong("verified", -1) == id
                && update.sameAsset(AppUpdates.pending(this));
        String action = ready ? tr("Установить обновление", "Install update")
                : id >= 0 ? tr("Ход загрузки", "Download progress") : tr("Скачать обновление", "Download update");
        libraryUpdate.addView(button(action, options.onAccent(), options.accent(), 16, () -> {
            try { startActivity(UpdateActivity.offer(this, update)); }
            catch (org.json.JSONException ignored) { /* Decline invalid metadata. */ }
        }), matchWrap());
        gap(libraryUpdate, 12);
    }
    private String updateBuild(String version, long build) {
        return build > 0 ? version + tr(" · сборка ", " · build ") + build : version;
    }
    private void navigate(ReaderNavigation.Tab tab, ReaderNavigation.Motion motion) {
        switch (tab) {
            case HOME -> {
                if (settingsOpen || !homeSelected) {
                    homeSelected = true;
                    library();
                    ReaderNavigation.arrive(root, shelfViewport(), motion);
                }
            }
            case DOWNLOADS -> showCatalog(true, motion);
            case SETTINGS -> {
                if (!settingsOverview) {
                    settingsY = 0;
                    settingsOverview();
                    ReaderNavigation.arrive(root, settingsScroll, motion);
                }
            }
            case SEARCH -> showCatalog(false, motion);
        }
    }
    private void showCatalog(boolean downloads, ReaderNavigation.Motion motion) {
        startCatalog(downloads, null, motion);
    }
    private void startCatalog(boolean downloads, OpenLibrary.Work work, ReaderNavigation.Motion motion) {
        if (libraryNotice != null) libraryNotice.dismiss();
        Intent intent = new Intent(this, CatalogActivity.class).putExtra(CatalogActivity.EXTRA_DOWNLOADS, downloads)
                .putExtra(CatalogActivity.EXTRA_DISCOVERY, !downloads);
        if (work != null) CatalogActivity.putWork(intent, work);
        if (motion != null) motion.put(intent);
        startActivityForResult(intent, CATALOG_REQUEST, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle());
    }
    private void arriveFromCatalog(Intent intent) {
        ReaderNavigation.Motion motion = ReaderNavigation.Motion.take(intent);
        if (motion != null) ReaderNavigation.arrive(root, settingsOverview ? settingsScroll : shelfViewport(), motion);
    }
    private void refreshCatalog(String id) {
        worker.execute(() -> {
            try {
                List<Books.Book> loaded = store.list();
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    books = loaded;
                    if (id == null) {
                        if (pendingDownloadBook == null && current == null && !settingsOpen) {
                            if (libraryList != null && libraryList.isAttachedToWindow()) refreshShelf();
                            else library();
                        }
                        return;
                    }
                    if (!id.equals(pendingDownloadBook)) return;
                    pendingDownloadBook = null;
                    for (Books.Book book : books) if (book.id().equals(id) && !prefs.getBoolean(key(book, "deleted"), false)) {
                        settingsOpen = false;
                        settingsOverview = settingsFromOverview = false;
                        restoreSettings = false;
                        open(book, false);
                        return;
                    }
                    if (current == null && !settingsOpen) library();
                    message(tr("Книга недоступна", "Book unavailable"),
                            tr("Если книга в корзине, восстановите её в библиотеке.", "If the book is in Trash, restore it from the library."));
                });
            } catch (Exception error) {
                runOnUiThread(() -> message(tr("Ошибка загрузки", "Loading failed"), error.getMessage()));
            }
        });
    }
    private void refreshResume() {
        resumeSection.removeAllViews();
        if (filter.equals("all")) books.stream()
                .filter(book -> !prefs.getBoolean(key(book, "deleted"), false)
                        && prefs.getString(key(book, "status"), "want").equals("reading")
                        && prefs.getLong(key(book, "opened"), 0) > 0)
                .max(Comparator.comparingLong(book -> prefs.getLong(key(book, "opened"), 0)))
                .ifPresent(book -> {
                    boolean compact = getResources().getConfiguration().screenHeightDp < 400;
                    TextView heading = label(tr("Продолжить чтение", "Continue reading"), compact ? 12 : 13, options.ink());
                    heading.setTypeface(Typeface.DEFAULT_BOLD);
                    if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
                    resumeSection.addView(heading, matchWrap());
                    gap(resumeSection, compact ? 4 : 8);
                    resumeSection.addView(continueCard(book), matchWrap());
                });
        updateResumeVisibility();
    }
    private void updateResumeVisibility() {
        resumeSection.setVisibility(query.isBlank() && resumeSection.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }
    private void refreshShelf() {
        if (adapter == null) { library(); return; }
        int first = libraryList.getFirstVisiblePosition();
        View row = libraryList.getChildAt(0);
        int offset = row == null ? 0 : row.getTop();
        refreshResume();
        adapter.refresh();
        if (first > 0 && first < libraryList.getCount()) libraryList.setSelectionFromTop(first, offset);
    }
    private View continueCard(Books.Book book) {
        var configuration = getResources().getConfiguration();
        boolean compact = configuration.screenHeightDp < 400;
        boolean wide = libraryWidth() >= 620 && configuration.fontScale < 1.6f;
        boolean roomy = !wide && libraryWidth() >= 320 && configuration.fontScale < 1.6f
                && configuration.screenHeightDp >= 540;
        LinearLayout card = row();
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable surface = shape(options.surface(), 20);
        surface.setStroke(dp(1), options.surfaceHigh());
        card.setBackground(feedback(surface));
        ImageView image = bookArtwork(book);
        image.setBackground(shape(options.background(), 8)); image.setClipToOutline(true);
        int width = roomy ? 112 : wide ? 60 : 48;
        card.addView(image, new LinearLayout.LayoutParams(dp(width), dp(width * 3 / 2))); space(card);
        LinearLayout detail = column();
        detail.setPaddingRelative(dp(4), 0, dp(4), 0);
        if (!compact && !author(book).isBlank()) detail.addView(label(author(book), 12, options.muted()));
        int percent = Math.min(100, (int) (100L * prefs.getInt(key(book, "anchor"), 0) / Math.max(1, book.text().length() - 1)));
        TextView name = label(title(book), roomy ? 23 : wide ? 20 : 17, options.ink());
        name.setTypeface(roomy || wide ? Typeface.create("serif", Typeface.BOLD) : Typeface.DEFAULT_BOLD);
        name.setMaxLines(compact ? 1 : 2); name.setEllipsize(TextUtils.TruncateAt.END); detail.addView(name);
        String summary = percent + "%";
        int remaining = prefs.getInt(key(book, "chapterWordsLeft"), 0);
        if (!compact && remaining > 0 && readingPace.personalized()) {
            int minutes = readingPace.minutesLeft(remaining);
            summary += tr(" · ≈ " + minutes + " мин до конца главы", " · ≈ " + minutes + " min left in chapter");
        }
        gap(detail, 6); detail.addView(label(summary, 12, options.muted())); gap(detail, 6);
        ProgressBar progress = libraryProgress(percent);
        progress.setTag("continue-progress");
        detail.addView(progress, new LinearLayout.LayoutParams(-1, dp(4)));
        if (roomy) {
            gap(detail, 8);
            Button read = button(tr("Читать дальше", "Continue reading"), options.onAccent(), options.accent(), 16, () -> open(book, false, true));
            read.setMinHeight(dp(52)); detail.addView(read, matchWrap());
        }
        card.addView(detail, weight());
        if (wide) {
            space(card);
            Button read = button(tr("Читать дальше", "Continue reading"), options.onAccent(), options.accent(), 16,
                    () -> open(book, false, true));
            read.setMinHeight(dp(52));
            card.addView(read, new LinearLayout.LayoutParams(dp(172), -2));
        }
        card.setContentDescription(tr("Продолжить чтение: ", "Continue reading: ") + title(book) + ", " + summary);
        card.setTag("continue-reading"); card.setFocusable(true); card.setOnClickListener(v -> open(book, false, true));
        return card;
    }
    private String filterLabel() {
        return filter.equals("collection") ? collectionFilter : filterLabel(filter);
    }
    private String filterLabel(String shelf) {
        return switch (shelf) {
            case "reading" -> tr("Читаю", "Reading");
            case "want" -> tr("Хочу прочитать", "Want to read");
            case "done" -> tr("Прочитано", "Finished");
            case "trash" -> tr("Корзина", "Trash");
            default -> tr("Все книги", "All books");
        };
    }
    private String shelfIcon(String shelf) {
        return switch (shelf) {
            case "reading" -> "book";
            case "want" -> "clock";
            case "done" -> "check";
            case "trash" -> "trash";
            default -> "library";
        };
    }
    private void filterDialog() {
        LinearLayout body = column();
        AlertDialog sheet = dialogs().setTitle(tr("Полки", "Shelves"))
                .setSubtitle(tr("Выберите, какие книги показать", "Choose which books to show"))
                .setView(body).create();
        for (String shelf : List.of("all", "reading", "want", "done")) {
            body.addView(shelfChoice(filterLabel(shelf), shelfIcon(shelf), filter.equals(shelf), () -> {
                sheet.dismiss();
                showShelf(shelf);
            }), matchWrap());
        }
        shelfDivider(body);
        var config = getResources().getConfiguration();
        boolean stacked = config.screenWidthDp < 360 || config.fontScale >= 1.6f;
        LinearLayout section = stacked ? column() : row();
        TextView heading = label(tr("Коллекции", "Collections"), 14, options.muted());
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setPaddingRelative(dp(12), 0, dp(8), 0);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        section.addView(heading, stacked ? matchWrap() : weight());
        section.addView(shelfAction(tr("Новая коллекция", "New collection"), "plus", () -> {
            sheet.dismiss();
            createCollection(null);
        }), stacked ? matchWrap() : new LinearLayout.LayoutParams(-2, -2));
        body.addView(section, matchWrap());

        Set<String> collections = collectionNames();
        for (String name : collections) {
            boolean selected = filter.equals("collection") && name.equals(collectionFilter);
            body.addView(shelfChoice(name, collectionIcon(name), selected, () -> {
                sheet.dismiss();
                showCollection(name);
            }), matchWrap());
        }
        if (filter.equals("collection") && collections.contains(collectionFilter)) {
            String name = collectionFilter;
            body.addView(shelfAction(tr("Изменить значок", "Change icon"), "edit", () -> {
                sheet.dismiss();
                chooseCollectionIcon(collectionIcon(name), icon -> {
                    prefs.edit().putString("collection.icon." + name, icon).apply();
                    library();
                });
            }), matchWrap());
        }
        shelfDivider(body);
        LinearLayout trash = row();
        trash.setMinimumHeight(dp(48));
        trash.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
        trash.setBackground(options.tonalFeedback(shape(Color.TRANSPARENT, 14), getResources().getDisplayMetrics().density));
        trash.setFocusable(true);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(new ReaderIcon(this, "trash", options.accent()));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        trash.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        space(trash);
        LinearLayout caption = column();
        TextView trashTitle = label(filterLabel("trash"), 14, options.ink());
        trashTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        caption.addView(trashTitle);
        caption.addView(label(tr("Удалённые книги", "Deleted books"), 12, options.muted()));
        trash.addView(caption, weight());
        ImageView arrow = new ImageView(this);
        arrow.setImageDrawable(new ReaderIcon(this, "next", options.muted()));
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        trash.addView(arrow, new LinearLayout.LayoutParams(dp(20), dp(20)));
        trash.setOnClickListener(v -> { sheet.dismiss(); showShelf("trash"); });
        body.addView(trash, matchWrap());
        sheet.show();
    }
    private Button shelfChoice(String title, String icon, boolean selected, Runnable action) {
        Button choice = button(title, options.ink(), Color.TRANSPARENT, 14, action);
        choice.setTextSize(14);
        choice.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        choice.setSelected(selected);
        choice.setBackground(options.tonalFeedback(shape(selected ? options.selection() : Color.TRANSPARENT, 14),
                getResources().getDisplayMetrics().density));
        choice.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, icon, options.accent()), null,
                selected ? new ReaderIcon(this, "check", options.accent()) : null, null);
        return choice;
    }
    private Button shelfAction(String title, String icon, Runnable action) {
        Button choice = shelfChoice(title, icon, false, action);
        choice.setTextColor(options.accent());
        return choice;
    }
    private void shelfDivider(LinearLayout body) {
        View divider = new View(this);
        divider.setBackgroundColor((options.outline() & 0x00ffffff) | 0x55000000);
        LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(-1, dp(1));
        placement.setMargins(dp(12), dp(4), dp(12), dp(2));
        body.addView(divider, placement);
    }
    private void showShelf(String shelf) {
        if (libraryNotice != null) libraryNotice.dismiss();
        boolean changed = !filter.equals(shelf) || shelf.equals("collection");
        homeSelected = shelf.equals("all");
        filter = shelf;
        libraryRow = 0;
        libraryBookIndex = -1;
        libraryOffset = 0;
        library();
        if (changed) ReaderNavigation.enter(shelfViewport());
    }
    private TreeSet<String> collectionNames() {
        TreeSet<String> names = new TreeSet<>(prefs.getStringSet("collections", Collections.emptySet()));
        for (Books.Book book : books) names.addAll(prefs.getStringSet(key(book, "collections"), Collections.emptySet()));
        return names;
    }
    private TreeSet<String> collectionsOf(Books.Book book) {
        return new TreeSet<>(prefs.getStringSet(key(book, "collections"), Collections.emptySet()));
    }
    private static final List<String> COLLECTION_ICONS = List.of("folder", "book", "library", "star", "bookmark", "globe", "clock", "sun");
    private String collectionIcon(String name) {
        String icon = prefs.getString("collection.icon." + name, "folder");
        return COLLECTION_ICONS.contains(icon) ? icon : "folder";
    }
    private void chooseCollectionIcon(String current, java.util.function.Consumer<String> selected) {
        String[] labels = {tr("Папка", "Folder"), tr("Книга", "Book"), tr("Библиотека", "Library"),
                tr("Звезда", "Star"), tr("Закладка", "Bookmark"), tr("Глобус", "Globe"),
                tr("Часы", "Clock"), tr("Солнце", "Sun")};
        dialogs().setTitle(tr("Значок коллекции", "Collection icon"))
                .setItemIcons(COLLECTION_ICONS.toArray(new String[0]))
                .setItems(labels, COLLECTION_ICONS.indexOf(current), (d, which) -> selected.accept(COLLECTION_ICONS.get(which)))
                .show();
    }
    private void createCollection(Books.Book book) {
        LinearLayout fields = column();
        EditText input = labeledField(fields, tr("Название", "Name"), "");
        String[] chosenIcon = {null};
        Button iconButton = button(tr("Значок коллекции", "Collection icon"), false, () -> {});
        iconButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        iconButton.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, "folder", options.ink()),
                null, new ReaderIcon(this, "next", options.muted()), null);
        iconButton.setOnClickListener(v -> {
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
            chooseCollectionIcon(Objects.requireNonNullElse(chosenIcon[0], "folder"), icon -> {
                chosenIcon[0] = icon;
                iconButton.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, icon, options.ink()),
                        null, new ReaderIcon(this, "next", options.muted()), null);
            });
        });
        fields.addView(iconButton, matchWrap());
        AlertDialog dialog = dialogs().setTitle(tr("Новая коллекция", "New collection")).setView(fields)
                .pinActions().setProminentAction()
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(tr("Создать", "Create"), null).create();
        dialog.setOnShowListener(v -> dialog.getButton(-1).setOnClickListener(button -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) { input.setError(tr("Введите название", "Enter a title")); return; }
            TreeSet<String> names = collectionNames();
            names.add(name);
            SharedPreferences.Editor change = prefs.edit().putStringSet("collections", names);
            if (chosenIcon[0] != null) change.putString("collection.icon." + name, chosenIcon[0]);
            if (book != null) {
                TreeSet<String> selected = collectionsOf(book);
                selected.add(name);
                change.putStringSet(key(book, "collections"), selected);
            }
            change.apply();
            dialog.dismiss();
            if (book == null) showCollection(name);
            else library();
        }));
        dialog.show();
    }
    private void showCollection(String name) {
        collectionFilter = name;
        showShelf("collection");
    }
    private String[] sortLabels() {
        return new String[]{tr("Последнее открытие", "Last opened"), tr("Название", "Title"), tr("Дата добавления", "Date added")};
    }
    private void setSort(int value) {
        sort = value;
        prefs.edit().putInt("sort", sort).apply();
    }
    private boolean gridEnabled() {
        return grid && (libraryWidth() >= 540 || prefs.contains("grid"));
    }
    private void gridToggle(LinearLayout content) {
        toggle(content, tr("Сетка обложек", "Cover grid"), gridEnabled(), checked -> {
            grid = checked;
            prefs.edit().putBoolean("grid", grid).apply();
        });
    }
    private void sortDialog() {
        LinearLayout controls = column();
        gridToggle(controls);
        gap(controls, 12);
        controls.addView(label(tr("Сортировка", "Sort order"), 14, options.muted()));
        gap(controls, 4);
        boolean oldGrid = gridEnabled();
        int oldSort = sort;
        AlertDialog sheet = dialogs().setTitle(tr("Вид и порядок", "View & sort")).setView(controls)
                .setItems(sortLabels(), sort, (d, value) -> setSort(value)).show();
        sheet.setOnDismissListener(d -> {
            if (!isDestroyed() && !isFinishing() && libraryNotice != null && (oldGrid != gridEnabled() || oldSort != sort))
                library();
        });
    }
    private class BookAdapter extends BaseAdapter {
        final List<Books.Book> visible = new ArrayList<>();
        final int columnCount = gridEnabled() && !filter.equals("trash") ? Math.max(1, Math.min(6, (libraryWidth() + 12) /
                (getResources().getConfiguration().fontScale >= 1.6f ? 320 : 145))) : 1;
        int columns() {
            return columnCount;
        }
        void refresh() {
            visible.clear();
            String[] terms = query.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}]+");
            for (Books.Book book : books) {
                boolean deleted = prefs.getBoolean(key(book, "deleted"), false);
                if (deleted != filter.equals("trash")) continue;
                if (terms.length > 0) {
                    String searchable = (title(book) + " " + author(book)).toLowerCase(Locale.ROOT).replace('ё', 'е');
                    if (!Arrays.stream(terms).allMatch(searchable::contains)) continue;
                }
                if (filter.equals("collection") && !prefs.getStringSet(key(book, "collections"), Collections.emptySet()).contains(collectionFilter)) continue;
                if (Arrays.asList("reading", "want", "done").contains(filter) && !prefs.getString(key(book, "status"), "want").equals(filter)) continue;
                visible.add(book);
            }
            if (sort == 0) visible.sort(Comparator.comparingLong((Books.Book b) -> prefs.getLong(key(b, "opened"), 0)).reversed());
            if (sort == 1) visible.sort(Comparator.comparing(MainActivity.this::title, String.CASE_INSENSITIVE_ORDER));
            if (filter.equals("trash")) {
                // Keep an active query editable, including when its last match is restored.
                if (!query.isEmpty()) librarySearchBar.setVisibility(View.VISIBLE);
                else if (visible.size() <= 1 || !librarySearch.hasFocus()) {
                    librarySearch.clearFocus();
                    librarySearchBar.setVisibility(View.GONE);
                }
            }
            notifyDataSetChanged();
        }
        @Override public int getCount() { return Math.max(1, (visible.size() + columns() - 1) / columns()); }
        @Override public Object getItem(int index) { return index; }
        @Override public long getItemId(int index) { return index; }
        @Override public View getView(int index, View recycled, android.view.ViewGroup parent) {
            if (visible.isEmpty()) {
                LinearLayout empty = column(); empty.setPadding(dp(16), dp(28), dp(16), dp(28));
                if (filter.equals("trash") && query.isBlank()) {
                    empty.addView(label(tr("Здесь появятся книги, которые вы уберёте из библиотеки.",
                            "Books you remove from your library will appear here."), 16, options.muted()));
                } else {
                    TextView heading = label(query.isBlank() ? tr("Полка пока пуста", "This shelf is empty")
                            : tr("Ничего не найдено", "No matching books"), 22, options.ink());
                    heading.setTypeface(Typeface.DEFAULT_BOLD); empty.addView(heading); gap(empty, 8);
                }
                if (!query.isBlank())
                    empty.addView(label(tr("Попробуйте другое название или имя автора.", "Try another title or author."), 15, options.muted()));
                gap(empty, 20);
                boolean emptyLibrary = query.isBlank() && filter.equals("all");
                Button emptyAction = button(emptyLibrary ? getString(R.string.add_book)
                        : query.isBlank() ? tr("Все книги", "All books") : tr("Сбросить поиск", "Clear search"), false, () -> {
                    if (!query.isBlank()) librarySearch.setText("");
                    else if (emptyLibrary) pickBooks();
                    else showShelf("all");
                });
                emptyAction.setEnabled(!emptyLibrary || !importing);
                empty.addView(emptyAction, matchWrap());
                if (emptyLibrary) {
                    gap(empty, 8);
                    empty.addView(libraryCategory(tr("Найти книги", "Find books"), "globe", () -> showCatalog(false, null)), matchWrap());
                }
                return empty;
            }
            boolean tiles = columns() > 1;
            LinearLayout line = tiles ? new LinearLayout(MainActivity.this) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    int width = (MeasureSpec.getSize(widthSpec) - dp(12) * (columns() - 1)) / columns();
                    for (int i = 0; i < getChildCount(); i += 2) getChildAt(i).getLayoutParams().width = Math.max(1, width);
                    super.onMeasure(widthSpec, heightSpec);
                }
            } : row();
            line.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            if (tiles) line.setTag("library-grid-row");
            line.setPadding(0, dp(4), 0, dp(4));
            for (int i = 0; i < columns(); i++) {
                int item = index * columns() + i;
                if (i > 0) line.addView(new View(MainActivity.this), new LinearLayout.LayoutParams(dp(12), 1));
                View cell = item < visible.size() ? bookCard(visible.get(item), tiles) : new View(MainActivity.this);
                line.addView(cell, tiles ? new LinearLayout.LayoutParams(0, -2) : weight());
            }
            return line;
        }
    }
    private int libraryWidth() {
        int width = getResources().getConfiguration().screenWidthDp;
        return Math.min(ReaderNavigation.MAX_WIDTH, width - 40) - ReaderNavigation.railWidth(this);
    }
    private View bookCard(Books.Book book, boolean tile) {
        boolean deleted = prefs.getBoolean(key(book, "deleted"), false);
        int percent = (int) (100L * prefs.getInt(key(book, "anchor"), 0) / Math.max(1, book.text().length() - 1));
        String state = prefs.getString(key(book, "status"), "want");
        String status = state.equals("reading") ? tr("Читаю", "Reading") : state.equals("done") ? tr("Прочитано", "Finished") : tr("В планах", "To read");
        if (state.equals("done")) percent = 100;
        String progressText = state.equals("want") ? status : status + " · " + percent + "%";
        if (tile) {
            View poster = posterCard(book, progressText, state.equals("reading") ? percent : -1);
            bindBookCard(poster, book, progressText);
            return poster;
        }
        if (!deleted) return shelfBookRow(book, progressText);
        LinearLayout card = column();
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setClipToOutline(true);
        GradientDrawable cardShape = shape(options.surface(), 16);
        cardShape.setStroke(dp(1), options.surfaceHigh());
        card.setBackground(feedback(cardShape));
        LinearLayout info = row();
        if (libraryWidth() >= 380 && getResources().getConfiguration().fontScale < 1.6f) {
            ImageView cover = bookArtwork(book);
            cover.setBackground(shape(options.background(), 10));
            cover.setClipToOutline(true);
            info.addView(cover, new LinearLayout.LayoutParams(dp(54), dp(81)));
            space(info);
        }
        LinearLayout detail = column();
        TextView titleView = label(title(book), 18, options.ink());
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setMaxLines(3);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setTooltipText(title(book));
        detail.addView(titleView);
        gap(detail, 4);
        String progress = state.equals("want") ? status + " · " + percent + "%" : progressText;
        detail.addView(label((author(book).isBlank() ? "" : author(book) + "  ·  ") + progress, 13, options.muted()));
        info.addView(detail, weight());
        card.addView(info);
        trashBookActions(card, book);
        return card;
    }
    private View shelfBookRow(Books.Book book, String status) {
        LinearLayout card = row();
        card.setPaddingRelative(dp(10), 0, 0, 0);
        card.setMinimumHeight(dp(48));
        card.setBackground(options.tonalFeedback(shape(options.surface(), 12), getResources().getDisplayMetrics().density));
        ImageView art = bookArtwork(book);
        art.setBackground(shape(options.surfaceHigh(), 6)); art.setClipToOutline(true);
        card.addView(art, new LinearLayout.LayoutParams(dp(28), dp(42))); space(card);
        LinearLayout captions = column();
        TextView name = label(title(book), 14, options.ink()); name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        captions.addView(name);
        if (!author(book).isBlank()) captions.addView(label(author(book), 12, options.muted()));
        captions.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        card.addView(captions, weight());
        Button actions = ReaderNavigation.toolbarItem(this, options, tr("Действия с книгой ", "Book actions for ") + title(book),
                "more", false, () -> bookMenu(book));
        card.addView(actions, new LinearLayout.LayoutParams(dp(48), dp(48)));
        bindBookCard(card, book, status);
        return card;
    }
    private ImageView bookArtwork(Books.Book book) { return bookArtwork(book, false); }
    private ImageView bookArtwork(Books.Book book, boolean poster) {
        ImageView cover = new ImageView(this);
        cover.setTag("book-artwork");
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Bitmap bitmap = covers.get(book.id());
        if (bitmap != null) cover.setImageBitmap(bitmap);
        else {
            cover.setImageDrawable(new CoverArt(poster ? "" : title(book), book.id().hashCode()));
            if (book.cover() != null && !covers.containsKey(book.id())) loadCover(book.id(), book.cover(), cover);
        }
        return cover;
    }
    private View posterCard(Books.Book book, String status, int progress) {
        FrameLayout card = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int height = Math.round(MeasureSpec.getSize(widthSpec) * 1.5f);
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
        };
        card.setTag("book-poster");
        card.setBackground(shape(options.surface(), 16));
        card.setClipToOutline(true);
        card.setForeground(options.tonalFeedback(shape(Color.TRANSPARENT, 16), getResources().getDisplayMetrics().density));
        ImageView cover = bookArtwork(book, true);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout overlay = column();
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        int scrim = 0xEC12111A;
        View fade = new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{Color.TRANSPARENT, scrim}));
        overlay.addView(fade, new LinearLayout.LayoutParams(-1, dp(28)));
        LinearLayout caption = column();
        caption.setPadding(dp(10), dp(3), dp(10), dp(10));
        caption.setBackgroundColor(scrim);
        TextView heading = label(title(book), 16, Color.WHITE);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setMaxLines(2); heading.setEllipsize(TextUtils.TruncateAt.END);
        caption.addView(heading, matchWrap());
        String author = author(book);
        if (!author.isBlank()) {
            TextView byline = label(author, 13, 0xFFE0D7EB);
            byline.setMaxLines(1); byline.setEllipsize(TextUtils.TruncateAt.END);
            caption.addView(byline, matchWrap());
        }
        gap(caption, 4);
        TextView state = label(status, 12, 0xFFE0D7EB);
        state.setMaxLines(1); state.setEllipsize(TextUtils.TruncateAt.END);
        caption.addView(state, matchWrap());
        if (progress >= 0) {
            gap(caption, 4);
            caption.addView(libraryProgress(progress), new LinearLayout.LayoutParams(-1, dp(4)));
        }
        overlay.addView(caption, matchWrap());
        card.addView(overlay, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        String actions = tr("Действия с книгой ", "Book actions for ") + title(book);
        Button more = ReaderNavigation.readingItem(this, options, actions, "more", () -> bookMenu(book));
        LayerDrawable menu = (LayerDrawable) more.getBackground();
        menu.setDrawable(0, options.tonalFeedback(shape(0xDA12111A, 18), getResources().getDisplayMetrics().density));
        menu.setLayerSize(0, dp(36), dp(36));
        menu.setLayerGravity(0, Gravity.CENTER);
        menu.setLayerInset(0, 0, 0, 0, 0);
        menu.setDrawable(1, new ReaderIcon(this, "more", Color.WHITE));
        card.addView(more, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END));
        return card;
    }
    private void bindBookCard(View card, Books.Book book, String status) {
        String author = author(book);
        card.setContentDescription(title(book) + (author.isEmpty() ? "" : ", " + author) + ", " + status);
        card.setTooltipText(title(book) + (author.isEmpty() ? "" : "\n" + author));
        card.setFocusable(true);
        card.setOnLongClickListener(view -> { bookMenu(book); return true; });
        card.setOnClickListener(v -> {
            if (libraryList != null) libraryRow = libraryList.getFirstVisiblePosition();
            open(book, false, true);
        });
    }
    private void trashBookActions(LinearLayout card, Books.Book book) {
        var config = getResources().getConfiguration();
        boolean stack = config.screenWidthDp < 460 || config.fontScale >= 1.6f;
        LinearLayout actions = stack ? column() : row();
        Button restore = button(tr("Восстановить", "Restore"), options.onSelection(), options.selection(), 14, () -> restoreBook(book));
        restore.setContentDescription(tr("Восстановить: ", "Restore: ") + title(book));
        restore.setTag("trash-restore:" + book.id());
        restore.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        Button delete = button(tr("Удалить навсегда", "Delete permanently"), options.error(), Color.TRANSPARENT, 12, () -> confirmDeleteBook(book));
        delete.setContentDescription(tr("Удалить навсегда: ", "Delete permanently: ") + title(book));
        delete.setTag("trash-delete:" + book.id());
        delete.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        delete.setBackground(options.tonalFeedback(shape(Color.TRANSPARENT, 12), getResources().getDisplayMetrics().density));
        restore.setEnabled(!DELETING_BOOKS.contains(book.id()));
        delete.setEnabled(restore.isEnabled());
        actions.addView(restore, stack ? matchWrap() : weight());
        if (stack) gap(actions, 8); else space(actions);
        actions.addView(delete, stack ? matchWrap() : weight());
        gap(card, 12);
        card.addView(actions, matchWrap());
    }
    private void restoreBook(Books.Book book) {
        if (DELETING_BOOKS.contains(book.id())) return;
        if (!prefs.getBoolean(key(book, "deleted"), false)) return;
        prefs.edit().remove(key(book, "deleted")).apply();
        refreshShelf();
        libraryNotice.show(tr("Книга восстановлена", "Book restored"), title(book), null, 0);
    }
    private void confirmDeleteBook(Books.Book book) {
        dialogs().withExplicitCancel().setTitle(tr("Удалить навсегда?", "Delete permanently?"))
                .setMessage(title(book) + "\n\n" + tr("Копия книги в MJReader, её прогресс, закладки и цитаты будут удалены. Восстановить книгу из корзины больше не получится.",
                        "The copy in MJReader, its progress, bookmarks and quotes will be removed. You won’t be able to restore it from Trash."))
                .setNegativeButton(tr("Отмена", "Cancel"), null)
                .setPositiveButton(tr("Удалить навсегда", "Delete permanently"), (dialog, which) -> deleteBook(book)).show();
    }
    private void deleteBook(Books.Book book) {
        String id = book.id();
        if (!DELETING_BOOKS.add(id)) return;
        adapter.refresh();
        worker.execute(() -> {
            try {
                boolean deleted = store.deletePermanently(book);
                runOnUiThread(() -> {
                    DELETING_BOOKS.remove(id);
                    MainActivity target = active.get();
                    if (target == null || target.isDestroyed() || target.isFinishing()) return;
                    if (deleted) {
                        target.books.removeIf(item -> item.id().equals(id));
                        target.pendingCovers.remove(id);
                        target.covers.remove(id);
                    }
                    if (target.current == null && !target.settingsOpen && target.libraryList != null && target.libraryList.isAttachedToWindow())
                        target.refreshShelf();
                });
            } catch (IOException error) {
                android.util.Log.w("MJReader", "Delete book", error);
                runOnUiThread(() -> {
                    DELETING_BOOKS.remove(id);
                    if (!isDestroyed() && !isFinishing()) {
                        if (libraryList != null && libraryList.isAttachedToWindow()) refreshShelf();
                        message(tr("Не удалось удалить книгу", "Could not delete book"), title(book));
                    }
                });
            }
        });
    }
    private void loadCover(String id, byte[] bytes, ImageView view) {
        List<WeakReference<ImageView>> waiting = pendingCovers.computeIfAbsent(id, key -> new ArrayList<>());
        waiting.add(new WeakReference<>(view));
        if (waiting.size() != 1) return;
        worker.execute(() -> {
            Bitmap bitmap = decodeCover(bytes);
            runOnUiThread(() -> {
                if (isDestroyed() || pendingCovers.get(id) != waiting) return;
                pendingCovers.remove(id);
                covers.put(id, bitmap);
                if (covers.size() > 24) covers.remove(covers.keySet().iterator().next());
                if (bitmap != null) for (var reference : waiting) {
                    ImageView image = reference.get();
                    if (image != null) image.setImageBitmap(bitmap);
                }
            });
        });
    }
    private static Bitmap decodeCover(byte[] bytes) {
        BitmapFactory.Options sizing = new BitmapFactory.Options();
        sizing.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, sizing);
        if (sizing.outWidth < 1 || sizing.outHeight < 1) return null;
        sizing.inSampleSize = 1;
        while (Math.max(sizing.outWidth, sizing.outHeight) / sizing.inSampleSize > 640) sizing.inSampleSize *= 2;
        sizing.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, sizing);
    }
    private void bookMenu(Books.Book book) {
        String[] actions = {
                tr("Коллекции", "Collections"), tr("Статус чтения", "Reading status"),
                tr("Управление книгой", "Manage book"), tr("В корзину", "Move to Trash")
        };
        dialogs().setTitle(title(book)).setItems(actions, (dialog, index) -> {
            switch (index) {
                case 0 -> assignCollections(book);
                case 1 -> {
                    List<String> statuses = List.of("want", "reading", "done");
                    String[] labels = statuses.stream().map(this::filterLabel).toArray(String[]::new);
                    int selected = statuses.indexOf(prefs.getString(key(book, "status"), "want"));
                    dialogs().setTitle(actions[1]).setItems(labels, selected, (d, value) -> {
                        prefs.edit().putString(key(book, "status"), statuses.get(value)).apply();
                        refreshShelf();
                    }).show();
                }
                case 2 -> manageBook(book);
                case 3 -> {
                    prefs.edit().putBoolean(key(book, "deleted"), true).apply();
                    refreshShelf();
                    showUndo(book, 0);
                }
            }
        }).show();
    }
    private void manageBook(Books.Book book) {
        String reset = tr("Сбросить прогресс", "Reset progress");
        List<String> actions = new ArrayList<>(List.of(tr("Название и автор", "Title & author"), reset));
        if (!book.id().startsWith("demo-")) actions.add(tr("Повторный импорт", "Reimport"));
        dialogs().setTitle(tr("Управление книгой", "Manage book")).setItems(actions.toArray(new String[0]), (d, index) -> {
            switch (index) {
                case 0 -> editBook(book);
                case 1 -> dialogs().setTitle(reset).setMessage(title(book)).setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(reset, (confirm, which) -> {
                            prefs.edit().putInt(book.id(), 0).putInt(key(book, "anchor"), 0).remove(key(book, "chapterWordsLeft"))
                                    .putString(key(book, "status"), "want").apply();
                            refreshShelf();
                        }).show();
                case 2 -> pickBooks(book.id());
            }
        }).show();
    }
    private void editBook(Books.Book book) {
        LinearLayout content = column();
        EditText title = labeledField(content, tr("Название", "Title"), title(book));
        EditText author = labeledField(content, tr("Автор", "Author"), author(book));
        AlertDialog dialog = dialogs().setTitle(tr("О книге", "Book details")).setView(content)
                .pinActions().setProminentAction()
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(tr("Сохранить", "Save"), null).create();
        dialog.setOnShowListener(v -> dialog.getButton(-1).setOnClickListener(view -> {
            if (title.getText().toString().trim().isEmpty()) { title.setError(tr("Введите название", "Enter a title")); return; }
            prefs.edit().putString(key(book, "title"), title.getText().toString().trim())
                    .putString(key(book, "author"), author.getText().toString().trim()).apply();
            refreshShelf(); dialog.dismiss();
        }));
        dialog.show();
    }
    private void assignCollections(Books.Book book) {
        Set<String> selected = collectionsOf(book);
        String[] names = collectionNames().toArray(new String[0]);
        boolean[] checked = new boolean[names.length];
        for (int i = 0; i < names.length; i++) checked[i] = selected.contains(names[i]);
        ReaderDialogs picker = dialogs().setTitle(tr("Коллекции", "Collections"))
                .setMultiChoiceItems(names, checked, (d, i, enabled) -> {
                    if (enabled) selected.add(names[i]); else selected.remove(names[i]);
                    prefs.edit().putStringSet(key(book, "collections"), new TreeSet<>(selected)).apply();
                    refreshShelf();
                })
                .setItemIcons(Arrays.stream(names).map(this::collectionIcon).toArray(String[]::new))
                .pinActions()
                .setNeutralButton(tr("Новая коллекция", "New collection"), (d, which) -> createCollection(book));
        if (names.length == 0) picker.setMessage(tr("Создайте коллекцию, чтобы добавить в неё эту книгу.",
                "Create a collection to add this book to it."));
        picker.show();
    }
    private void pickBooks() { pickBooks(null); }
    private void pickBooks(String bookId) {
        if (importing) return;
        if (libraryNotice != null) libraryNotice.dismiss();
        reimportId = bookId;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/epub+zip", "text/plain", "application/octet-stream",
                "application/x-fictionbook+xml", "application/x-fictionbook", "application/fb2+xml",
                "application/fb2+zip", "application/zip", "application/x-zip-compressed", "application/xml", "text/xml"});
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, bookId == null);
        startActivityForResult(intent, bookId == null ? 1 : 2);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == UPDATE_SETTINGS_REQUEST) {
            if (settingsOpen && result == RESULT_OK && data != null && data.hasExtra("section")) {
                openSettingsSection(Section.valueOf(data.getStringExtra("section")));
            } else if (settingsOpen && result == RESULT_OK && data != null && data.hasExtra("tab")) {
                navigate(ReaderNavigation.Tab.valueOf(data.getStringExtra("tab")), null);
            } else if (settingsMenu != null) settingsMenu.refresh(Section.UPDATES);
            return;
        }
        if (request == CATALOG_REQUEST) {
            if (result == RESULT_OK && data != null && data.getBooleanExtra(CatalogActivity.EXTRA_DISCOVERY, false)) {
                showCatalog(false, ReaderNavigation.Motion.take(data));
                return;
            }
            if (result == RESULT_OK && data != null && data.hasExtra(CatalogActivity.EXTRA_SETTINGS)) {
                ReaderNavigation.Motion motion = ReaderNavigation.Motion.take(data);
                if (data.getBooleanExtra(CatalogActivity.EXTRA_SETTINGS, false)) navigate(ReaderNavigation.Tab.SETTINGS, motion);
                else {
                    if (settingsOpen || !homeSelected) navigate(ReaderNavigation.Tab.HOME, motion);
                    else ReaderNavigation.arrive(root, shelfViewport(), motion);
                }
            }
            String book = result == RESULT_OK && data != null ? data.getStringExtra(CatalogActivity.EXTRA_READ_BOOK) : null;
            if (book != null) pendingDownloadBook = book;
            if (libraryLoaded) refreshCatalog(book);
            return;
        }
        if (request != 1 && request != 2) return;
        String repairId = request == 2 ? reimportId : null;
        if (request == 2) reimportId = null;
        if (result != RESULT_OK || data == null) return;
        if (request == 2 && repairId == null) {
            message(tr("Повторный импорт", "Reimport"), tr("Выберите повторный импорт в меню книги ещё раз.", "Choose Reimport from the book menu again."));
            return;
        }
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;
        if (repairId != null && uris.size() != 1) {
            message(tr("Повторный импорт", "Reimport"), tr("Выберите один исходный файл этой книги.", "Choose one original file for this book."));
            return;
        }
        importUris(uris, repairId, false);
    }
    private void importUris(List<Uri> uris, String repairId, boolean openExisting) {
        if (libraryNotice != null) libraryNotice.dismiss();
        importing = true;
        batchRunning = true;
        library();
        Set<String> knownIds = new HashSet<>();
        for (Books.Book book : books) knownIds.add(book.id());
        worker.execute(() -> {
            StringBuilder report = new StringBuilder();
            List<Books.Book> imported = new ArrayList<>();
            int index = 0;
            for (Uri uri : uris) {
                int number = ++index;
                runOnUiThread(() -> {
                    MainActivity target = active.get();
                    if (target != null && target.importStatus != null)
                        target.importStatus.setText(target.tr("Импорт ", "Import ") + number + target.tr(" из ", " of ") + uris.size());
                });
                try {
                    Books.Book book = store.importBook(uri, repairId);
                    imported.add(book);
                    boolean added = knownIds.add(book.id());
                    report.append(title(book)).append(" — ").append(added ? tr("добавлена", "added")
                            : tr("обложка, оглавление и иллюстрации обновлены", "cover, contents and illustrations updated")).append("\n");
                } catch (Exception e) {
                    if (openExisting && e instanceof Books.DuplicateBook duplicate) {
                        try {
                            Books.Book existing = store.list().stream().filter(book -> book.id().equals(duplicate.id)).findFirst().orElse(null);
                            if (existing != null) { imported.add(existing); continue; }
                        } catch (Exception ignored) { }
                    }
                    String name = uri.getLastPathSegment();
                    try (android.database.Cursor cursor = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
                    } catch (Exception ignored) {}
                    report.append(name).append(" — ").append(e instanceof Books.DifferentBook
                            ? tr("это другой файл. Выберите исходный файл этой книги; библиотека не изменена.", "this is a different book. Choose its original file; the library was not changed.")
                            : e instanceof Books.DuplicateBook
                            ? (repairId != null ? tr("книга уже обновлена, изменений нет", "book is already up to date")
                                    : tr("уже в библиотеке (проверьте также корзину)", "already in library (also check Trash)"))
                            : tr("не удалось прочитать. Выберите TXT, FB2 или EPUB без DRM. ", "could not read. Choose TXT, FB2 or DRM-free EPUB. ") + e.getMessage()).append("\n");
                }
            }
            List<Books.Book> refreshed;
            try { refreshed = store.list(); }
            catch (Exception e) { refreshed = null; }
            List<Books.Book> loaded = refreshed;
            runOnUiThread(() -> {
                batchRunning = false;
                MainActivity target = active.get();
                if (target == null || target.isDestroyed()) return;
                target.importing = false;
                if (loaded != null) target.books = loaded;
                target.pendingCovers.clear();
                target.covers.clear();
                target.filter = "all"; target.query = "";
                target.library();
                if (uris.size() == 1 && imported.size() == 1) target.open(imported.get(0), false);
                else if (imported.size() == uris.size())
                    target.libraryNotice.show(target.tr("Импортировано книг — ", "Books imported — ") + imported.size(), "", null, 0);
                else target.message(target.tr("Результат импорта", "Import results"), report.toString());
                target.openPendingFile();
            });
        });
    }
    private void open(Books.Book book, boolean mode) { open(book, mode, false); }
    private void open(Books.Book book, boolean mode, boolean fromLibrary) {
        stopBookTransition();
        if (prefs.getBoolean(key(book, "deleted"), false)) { showShelf("trash"); return; }
        pause();
        current = book;
        reading = null;
        focus = mode;
        options = ReaderOptions.load(prefs, book.id());
        if (fromLibrary && startup == null)
            bookTransition = BookTransition.start(root, true, () -> bookTransition = null);
        // Build token offsets away from the UI thread, including older imported books.
        shell(bookTransition != null);
        loadingScreen(title(book), getString(R.string.importing));
        worker.execute(() -> {
            ReadingText loaded = ReadingText.forReader(book.text());
            boolean hasContent = !loaded.words.isEmpty() || book.text().indexOf('\uFFFC') >= 0;
            runOnUiThread(() -> {
                if (isDestroyed() || current != book) return;
                if (!hasContent) { library(); return; }
                reading = loaded;
                int savedAnchor = prefs.getInt(key(book, "anchor"), -1);
                anchor = savedAnchor < 0 ? ReadingText.legacyOffset(book.text(), prefs.getInt(book.id(), 0))
                        : Math.min(book.text().length() - 1, savedAnchor);
                position = reading.wordAt(anchor);
                focus = mode && !reading.words.isEmpty();
                speed = options.number("speed", prefs.getInt("speed", 300));
                prefs.edit().putLong(key(book, "opened"), System.currentTimeMillis())
                        .putString(key(book, "status"), prefs.getString(key(book, "status"), "want").equals("done") ? "done" : "reading").apply();
                reader(bookTransition != null);
                if (restoreSettings) restoreSettingsPage();
            });
        });
    }
    private void stopBookTransition() {
        if (bookTransition != null) bookTransition.cancel();
    }
    private void readingViewportReady(View viewport) {
        if (!viewport.isLaidOut()) return;
        if (bookTransition != null) bookTransition.reveal();
        if (themeTransition != null) themeTransition.reveal();
    }
    private void reader() { reader(false); }
    private void returnToText() {
        focus = false;
        fullscreen = false;
        reader();
    }
    private void reader(boolean movingBook) {
        pause();
        focusView = null;
        play = null;
        textScroll = null;
        pageReader = null;
        body = null;
        shell(movingBook);
        header = column();
        if (focus) {
            focusScreen();
            focusReadingSurface(focusView);
            setFullscreen(fullscreen);
            return;
        }
        boolean compact = getResources().getConfiguration().screenHeightDp < 400;
        int controlHeight = compact ? dp(48) : -2;
        LinearLayout top = row();
        Button back = ReaderNavigation.readingItem(this, options,
                getString(R.string.back), "back", this::leaveBook);
        top.addView(back, new LinearLayout.LayoutParams(dp(48), controlHeight));
        space(top);
        LinearLayout identity = column();
        TextView title = label(title(current), 16, options.ink());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTag("reader-book-title");
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (!compact) identity.addView(title);
        chapterLabel = label("", compact ? 14 : 16, options.ink());
        chapterLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        chapterLabel.setMaxLines(1); chapterLabel.setEllipsize(TextUtils.TruncateAt.END);
        ReaderIcon contentsArrow = new ReaderIcon(this, "down", options.muted());
        contentsArrow.setBounds(0, 0, dp(18), dp(18));
        chapterLabel.setCompoundDrawablesRelative(null, null, contentsArrow, null);
        chapterLabel.setCompoundDrawablePadding(dp(4));
        identity.addView(chapterLabel, new LinearLayout.LayoutParams(-2, -2));
        // A chapter title can replace the book title. Keep the reading viewport
        // the same height when the second line appears or disappears.
        if (!compact) {
            title.setIncludeFontPadding(false);
            chapterLabel.setIncludeFontPadding(false);
        }
        identity.setMinimumHeight(compact ? dp(48) : Math.max(dp(48), title.getLineHeight() + chapterLabel.getLineHeight()));
        identity.setGravity(Gravity.CENTER_VERTICAL);
        identity.setBackground(feedback(shape(options.background(), 12)));
        identity.setFocusable(true); identity.setOnClickListener(v -> contents());
        identity.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        identity.setContentDescription(tr("Оглавление: ", "Contents: ") + title(current));
        top.addView(identity, new LinearLayout.LayoutParams(0, -2, 1));
        space(top);
        top.addView(ReaderNavigation.readingItem(this, options, quickSizeLabel(),
                "type", this::quickAppearance), new LinearLayout.LayoutParams(dp(48), controlHeight));
        space(top);
        Button menu = ReaderNavigation.readingItem(this, options, tr("Меню чтения", "Reading menu"), "more", this::readerMenu);
        menu.setTag("reader-menu");
        top.addView(menu, new LinearLayout.LayoutParams(dp(48), controlHeight));
        header.addView(top);
        if (!compact) {
            gap(header, 8);
            View divider = new View(this);
            divider.setBackgroundColor(options.surfaceHigh());
            header.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        updateChapterLabel();
        root.addView(header);
        textScreen();
        focusReadingSurface(pageReader != null ? pageReader : body);
        setFullscreen(fullscreen);
    }
    // Without an input focus, Android consumes the first Page Up/Down after a tap
    // to focus the toolbar. Keep the reading surface ready for hardware keys.
    private void focusReadingSurface(View surface) {
        surface.setFocusableInTouchMode(true);
        if (surface.isInTouchMode()) surface.requestFocus();
    }
    // LineBreaker constants are inlined; the TextView setters exist since API 26.
    @android.annotation.SuppressLint({"NewApi", "ClickableViewAccessibility"})
    private void textScreen() {
        if (options.flag("pages", false)) {
            int version = renderVersion;
            // Snapshot notes before the layout worker uses them.
            JSONArray notes = bookmarkData();
            Books.Book book = current;
            ReaderOptions appearance = new ReaderOptions(options.values.toString());
            pageReader = new ReaderPages(this, book, appearance, anchor, worker,
                    (from, to) -> styledText(book, appearance, from, to, notes), (offset, direction) -> {
                        if (version != renderVersion) return;
                        anchor = offset; position = reading.wordAt(anchor);
                        if (direction > 0) measureReadingAdvance(true); else rebaseReadingPace(true);
                        updateTextProgress(); save();
                        readingViewportReady(pageReader);
                    }, this::paragraphActions, this::showNote, () -> setFullscreen(!fullscreen, pageReader.isInTouchMode()));
            // Panel motion can draw into the space vacated by the header and footer.
            root.setClipChildren(false);
            root.addView(pageReader, new LinearLayout.LayoutParams(-1, 0, 1));
        } else scrollScreen();
        readingFooter();
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void scrollScreen() {
        int version = renderVersion;
        textScroll = new ScrollView(this);
        body = label("", options.number("size", prefs.getInt("typeSize", 21)), options.ink());
        configureParagraphs(body, current.text());
        int margin = dp(options.number("margin", 8));
        body.setPadding(margin, dp(12), margin, dp(24));
        int[] window = ReaderText.window(current.text(), anchor);
        textStart = window[0]; textEnd = window[1];
        textScroll.addView(body);
        root.addView(textScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        textScroll.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (version != renderVersion) return;
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)
                rebaseReadingPace(!restoring && controlsAnimation == null);
            // Fit the measured column, including the user's margins and the tablet width limit.
            if (right - left != oldRight - oldLeft && right > left) applyReadingText();
            if (fullscreen && controlsAnimation == null && !restoring) loadVisiblePictures();
        });
        body.setOnClickListener(v -> { if (version == renderVersion) setFullscreen(!fullscreen, v.isInTouchMode()); });
        body.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (version == renderVersion) ReaderText.noteActions(current, info, textStart, textEnd);
            }
            @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
                int index = action - ReaderText.NOTE_ACTION;
                if (version == renderVersion && index >= 0 && index < current.notes().size())
                    return showNote(current.notes().get(index).start());
                return super.performAccessibilityAction(host, action, args);
            }
        });
        GestureDetector gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(android.view.MotionEvent event) { return true; }
            @Override public boolean onSingleTapUp(android.view.MotionEvent event) {
                if (version != renderVersion) return false;
                int offset = ReaderText.noteHit(current, body.getLayout(), textStart, textStart, textEnd,
                        event.getX() - body.getPaddingLeft(), event.getY() - body.getPaddingTop(), getResources().getDisplayMetrics().density);
                if (offset >= 0 && showNote(offset)) return true;
                body.performClick();
                return true;
            }
            @Override public void onLongPress(android.view.MotionEvent event) {
                if (version == renderVersion) paragraphActions(textStart + body.getOffsetForPosition(event.getX(), event.getY()));
            }
        });
        // Taps toggle controls; vertical gestures remain native scrolling.
        body.setOnTouchListener((view, event) -> gestures.onTouchEvent(event));
        body.setOnLongClickListener(view -> {
            if (version != renderVersion) return false;
            paragraphActions(anchor);
            return true;
        });
        restoring = true;
        textScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (restoring || version != renderVersion || body.getLayout() == null || y == oldY) return;
            int line = body.getLayout().getLineForVertical(Math.max(0, y - body.getPaddingTop()));
            anchor = textStart + body.getLayout().getLineStart(line);
            position = reading.wordAt(anchor);
            if (canMeasureReading() && !view.isLayoutRequested()) {
                handler.removeCallbacks(sampleScrollPace);
                if (y > oldY) handler.postDelayed(sampleScrollPace, 220);
                else rebaseReadingPace(true);
            }
            updateTextProgress();
            save();
            loadVisiblePictures();
            int edge = Math.max(dp(200), textScroll.getHeight() * 2);
            if ((textStart > 0 && y < edge) || (textEnd < current.text().length() && body.getHeight() - y - textScroll.getHeight() < edge)) {
                int[] next = ReaderText.window(current.text(), anchor);
                if (next[0] != textStart || next[1] != textEnd) {
                    restoring = true;
                    textScroll.fling(0);
                    textScroll.post(() -> {
                        if (version != renderVersion) return;
                        textStart = next[0]; textEnd = next[1];
                        applyReadingText();
                    });
                }
            }
        });
    }
    private void readingFooter() {
        var configuration = getResources().getConfiguration();
        boolean compact = configuration.screenHeightDp < 400;
        boolean pages = options.flag("pages", false);
        footer = column();
        textProgress = null;
        if (!pages && configuration.screenHeightDp >= 610 && configuration.fontScale < 1.6f) {
            readingDock();
            return;
        }
        footer.setPadding(dp(8), compact ? 0 : dp(4), dp(8), compact ? 0 : dp(4));
        footer.setBackground(compact ? shape(options.surface(), 20) : ReaderNavigation.panel(this, options));
        LinearLayout navigation = row();
        previousPageButton = nextPageButton = null;
        if (pages) {
            Button previous = ReaderNavigation.readingItem(this, options, getString(R.string.previous_page),
                    "back", () -> turnPage(-1, true));
            previousPageButton = previous;
            navigation.addView(previous, new LinearLayout.LayoutParams(dp(48), compact ? dp(48) : -2));
        }
        counter = label("", compact ? 13 : 14, options.muted());
        counter.setGravity((pages ? Gravity.CENTER_HORIZONTAL : Gravity.START) | Gravity.CENTER_VERTICAL);
        counter.setMinHeight(dp(48));
        counter.setMaxLines(1); counter.setEllipsize(TextUtils.TruncateAt.END);
        counter.setPaddingRelative(dp(8), 0, dp(8), 0);
        navigation.addView(counter, new LinearLayout.LayoutParams(0, -2, 1));
        if (pages) {
            Button next = ReaderNavigation.readingItem(this, options, getString(R.string.next_page),
                    "forward", () -> turnPage(1, true));
            nextPageButton = next;
            navigation.addView(next, new LinearLayout.LayoutParams(dp(48), compact ? dp(48) : -2));
        }
        if (!compact) {
            space(navigation);
            Button bookmark = ReaderNavigation.readingItem(this, options, tr("Добавить закладку", "Add bookmark"), "bookmark", this::addBookmark);
            navigation.addView(bookmark, new LinearLayout.LayoutParams(dp(48), dp(48)));
            if (!reading.words.isEmpty()) {
                space(navigation);
                Button rsvp = ReaderNavigation.readingItem(this, options, getString(R.string.rsvp_action),
                        "rsvp", this::startWordMode);
                navigation.addView(rsvp, new LinearLayout.LayoutParams(dp(48), dp(48)));
            }
        }
        footer.addView(navigation);
        LinearLayout.LayoutParams dock = new LinearLayout.LayoutParams(-1, -2);
        dock.topMargin = dp(8);
        root.addView(footer, dock);
        updateTextProgress();
    }
    private void readingDock() {
        previousPageButton = nextPageButton = null;
        footer.setPadding(dp(8), dp(6), dp(8), dp(3));
        footer.setBackground(ReaderNavigation.panel(this, options));
        LinearLayout summary = column();
        summary.setPaddingRelative(dp(12), dp(7), dp(12), 0);
        summary.setMinimumHeight(dp(48));
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setFocusable(true);
        summary.setBackground(options.tonalFeedback(shape(Color.TRANSPARENT, 12), getResources().getDisplayMetrics().density));
        summary.setOnClickListener(v -> chooseReadingPosition());
        textProgress = libraryProgress(0);
        summary.addView(textProgress, new LinearLayout.LayoutParams(-1, dp(4)));
        gap(summary, 4);
        LinearLayout line = row();
        counter = label("", 12, options.muted()); counter.setMaxLines(1); counter.setEllipsize(TextUtils.TruncateAt.END);
        line.addView(counter, weight());
        ImageView next = new ImageView(this);
        next.setImageDrawable(new ReaderIcon(this, "next", options.muted()));
        next.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(next, new LinearLayout.LayoutParams(dp(16), dp(16)));
        summary.addView(line, matchWrap());
        footer.addView(summary, matchWrap());
        LinearLayout actions = row();
        actions.setTag("reader-panel-actions");
        actions.addView(dockAction(tr("Главы", "Chapters"), tr("Оглавление", "Contents"), "list", this::contents), weight());
        actions.addView(dockAction(tr("Закладка", "Bookmark"), tr("Добавить закладку", "Add bookmark"), "bookmark", this::addBookmark), weight());
        Button theme = dockAction(tr("Тема", "Theme"), readingThemeAction(), "sun", () -> {});
        theme.setTag("theme-control");
        theme.setOnClickListener(view -> toggleReadingTheme(ThemeTransition.centerOnScreen(view)));
        actions.addView(theme, weight());
        if (!reading.words.isEmpty()) actions.addView(dockAction(tr("По слову", "One word"),
                getString(R.string.rsvp_action), "rsvp", this::startWordMode), weight());
        footer.addView(actions, matchWrap());
        LinearLayout.LayoutParams dock = new LinearLayout.LayoutParams(-1, -2);
        dock.topMargin = dp(8);
        root.addView(footer, dock);
        updateTextProgress();
    }
    private Button dockAction(String caption, String description, String icon, Runnable action) {
        Button button = ReaderNavigation.readingItem(this, options, description, icon, action);
        button.setText(caption); button.setTextSize(11); button.setAllCaps(false);
        button.setTextColor(icon.equals("rsvp") ? options.accent() : options.muted());
        button.setGravity(Gravity.CENTER); button.setPadding(0, dp(4), 0, 0);
        ReaderIcon glyph = new ReaderIcon(this, icon, icon.equals("rsvp") ? options.accent() : options.ink());
        glyph.setBounds(0, 0, dp(20), dp(20));
        button.setCompoundDrawablesRelative(null, glyph, null, null);
        button.setBackground(options.tonalFeedback(shape(Color.TRANSPARENT, 12), getResources().getDisplayMetrics().density));
        return button;
    }
    private void chooseReadingPosition() {
        int initial = (int) (100L * anchor / Math.max(1, current.text().length() - 1));
        int[] selected = {initial};
        LinearLayout content = column();
        range(content, tr("Процент книги", "Book percentage"), 0, 100, initial, p -> selected[0] = p);
        dialogs().setTitle(tr("Позиция в книге", "Position in book")).setView(content)
                .setNegativeButton(tr("Отмена", "Cancel"), null)
                .setPositiveButton(tr("Перейти", "Go to"), (d, which) ->
                        jump((int) ((current.text().length() - 1L) * selected[0] / 100))).show();
    }
    private String readingThemeAction() {
        return options.light() ? tr("Включить тёмную тему", "Switch to dark theme")
                : tr("Включить сепию", "Switch to sepia");
    }
    private void toggleReadingTheme(PointF origin) { changeTheme(options.light() ? 0 : 3, origin); }
    private void changeTheme(int value, PointF origin) {
        if (options.number("theme", 0) == value) return;
        stopThemeTransition();
        View focused = root.findFocus();
        Object focusTag = focused == null ? null : focused.getTag();
        stopBookTransition();
        themeTransition = ThemeTransition.start(root, origin, () -> themeTransition = null);
        options.put("theme", value);
        changedOptions();
        if (focusTag != null && (settingsOpen || "theme-control".equals(focusTag) || "reader-menu".equals(focusTag))) {
            View control = root.findViewWithTag(focusTag);
            if (control != null) control.requestFocus();
        }
        if (themeTransition != null && (settingsOpen || focus)) root.postOnAnimation(themeTransition::reveal);
    }
    private void stopThemeTransition() {
        if (themeTransition != null) themeTransition.cancel();
    }
    private Button readerAction(String icon, String description, Runnable action) {
        Button button = button("", false, action);
        button.setContentDescription(description);
        button.setTooltipText(description);
        boolean quiet = icon.equals("settings") || icon.equals("back") || icon.equals("download");
        boolean vivid = icon.equals("plus") && options.vividSelection();
        GradientDrawable fill = vivid ? options.vividSelection(getResources().getDisplayMetrics().density, 16)
                : shape(quiet ? options.background() : options.surface(), 16);
        LayerDrawable background = new LayerDrawable(new Drawable[]{feedback(fill), new ReaderIcon(this, icon, options.ink())});
        background.setLayerSize(1, dp(24), dp(24));
        background.setLayerGravity(1, Gravity.CENTER);
        button.setBackground(background);
        return button;
    }
    private void applyReadingText() {
        if (body == null || current == null || focus) return;
        int version = renderVersion, from = textStart, to = textEnd;
        Books.Book book = current;
        ReaderOptions appearance = options;
        SpannableString styled = styledText(book, appearance, from, to, bookmarkData());
        int width = Math.max(1, textScroll.getWidth() - body.getPaddingLeft() - body.getPaddingRight());
        int height = Math.max(1, textScroll.getHeight() - body.getPaddingTop() - body.getPaddingBottom());
        int illustrationInk = appearance.illustrationInk();
        worker.execute(() -> {
            ReaderText.illustrate(book, styled, from, width, height, illustrationInk);
            runOnUiThread(() -> {
                if (version != renderVersion || from != textStart || to != textEnd || body == null) return;
                restoring = true;
                body.setText(styled);
                restoreAfterLayout();
            });
        });
    }
    private SpannableString styledText(Books.Book book, ReaderOptions appearance, int from, int to, JSONArray notes) {
        SpannableString styled = ReaderText.style(this, book, appearance, from, to);
        for (int i = 0; i < notes.length(); i++) {
            JSONObject note = notes.optJSONObject(i);
            if (note == null) continue;
            int originalStart = note.optInt("offset");
            int originalEnd = note.optInt("end", originalStart);
            int start = Math.max(originalStart, from) - from;
            int end = Math.min(originalEnd, to) - from;
            if (start >= 0 && end > start && end <= styled.length()) {
                int accent = appearance.accent();
                styled.setSpan(new android.text.style.BackgroundColorSpan(Color.argb(45, Color.red(accent), Color.green(accent), Color.blue(accent))),
                        start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return styled;
    }
    private void loadVisiblePictures() {
        if (body == null || textScroll == null || body.getLayout() == null || !(body.getText() instanceof Spanned text)) return;
        int version = renderVersion, request = ++pictureRequest;
        android.text.Layout layout = body.getLayout();
        int y = Math.max(0, textScroll.getScrollY() - body.getPaddingTop());
        int from = layout.getLineStart(layout.getLineForVertical(y));
        int to = layout.getLineEnd(layout.getLineForVertical(y + textScroll.getHeight()));
        worker.execute(() -> {
            ReaderText.loadPictures(text, from, to);
            runOnUiThread(() -> { if (version == renderVersion && request == pictureRequest) body.invalidate(); });
        });
    }
    private boolean showNote(int offset) {
        if (current == null || offset < 0) return false;
        for (Books.Note note : current.notes()) if (offset >= note.start() && offset < note.end()) {
            if (notePopup != null) notePopup.dismiss();
            int[] sentence = ReadingText.sentence(current.text(), note.start(), note.end());
            Path selection = new Path(); View source = pageReader != null ? pageReader : body;
            if (pageReader != null) selection = pageReader.selection(sentence[0], sentence[1]);
            else if (body != null && body.getLayout() != null) {
                int from = Math.max(sentence[0], textStart) - textStart, to = Math.min(sentence[1], textEnd) - textStart;
                if (to > from) body.getLayout().getSelectionPath(from, to, selection);
                selection.offset(body.getPaddingLeft(), body.getPaddingTop());
            }
            int[] rootPosition = new int[2], sourcePosition = new int[2]; root.getLocationOnScreen(rootPosition);
            if (source != null) source.getLocationOnScreen(sourcePosition);
            selection.offset(sourcePosition[0] - rootPosition[0], sourcePosition[1] - rootPosition[1]);
            Rect visible = new Rect();
            if (source != null && source.getGlobalVisibleRect(visible)) {
                Path clip = new Path(); clip.addRect(visible.left - rootPosition[0], visible.top - rootPosition[1],
                        visible.right - rootPosition[0], visible.bottom - rootPosition[1], Path.Direction.CW);
                selection.op(clip, Path.Op.INTERSECT);
            } else selection.reset();
            ReaderSpotlight backdrop = new ReaderSpotlight(this, root, selection, options);
            backdrop.setContentDescription(current.text().substring(sentence[0], sentence[1]));
            RectF location = new RectF(); selection.computeBounds(location, true); location.offset(rootPosition[0], rootPosition[1]);
            notePopup = dialogs().setTitle(tr("Сноска ", "Note ") + current.text().substring(note.start(), note.end()))
                    .setMessage(note.text()).setPositiveButton(android.R.string.ok, null).setBackdrop(backdrop, location).create();
            notePopup.setOnDismissListener(d -> notePopup = null);
            notePopup.show();
            return true;
        }
        return false;
    }
    private void paragraphActions(int offset) {
        Books.Book book = current;
        if (book == null || offset < 0 || offset >= book.text().length()) return;
        ReaderPages pages = pageReader;
        TextView textView = body;
        View source = pages != null ? pages : textView != null ? textView : focusView;
        if (source == null || !source.isAttachedToWindow()) return;
        int min = pages != null ? pages.start() : textView != null ? textStart : 0;
        int max = pages != null ? pages.end() : textView != null ? textEnd : book.text().length();
        int from = Math.max(min, offset - 720), to = Math.min(max, offset + 720);
        if (to <= from) return;
        String bookText = book.text();
        if (Character.isLowSurrogate(bookText.charAt(from))) from++;
        if (to < bookText.length() && Character.isLowSurrogate(bookText.charAt(to))) to--;
        String excerpt = bookText.substring(from, to);
        if (excerpt.isBlank()) return;
        int windowStart = textStart;
        ReadingSelection.Geometry geometry = new ReadingSelection.Geometry() {
            @Override public Path path(int start, int end) {
                if (pages != null) return pages.selection(start, end);
                Path selection = new Path();
                if (textView != null && textView.getLayout() != null) {
                    textView.getLayout().getSelectionPath(start - windowStart, end - windowStart, selection);
                    selection.offset(textView.getTotalPaddingLeft(), textView.getTotalPaddingTop());
                }
                return selection;
            }
            @Override public int offset(float x, float y) {
                if (pages != null) return pages.offsetAt(x, y);
                return textView == null ? -1 : textView.getOffsetForPosition(x, y) + windowStart;
            }
        };
        closeReadingSelection();
        readingSelection = new ReadingSelection(this, source, geometry, options, excerpt, from, offset,
                translationEngine, passage -> copyPassage(book, passage), (start, end) -> {
                    closeReadingSelection();
                    if (current == book) addBookmark(start, end);
                }, this::closeReadingSelection);
        readerAccessibility = root.getImportantForAccessibility();
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        FrameLayout host = findViewById(android.R.id.content);
        readingSelection.setPadding(0, root.getPaddingTop(), 0, root.getPaddingBottom());
        host.addView(readingSelection, new FrameLayout.LayoutParams(-1, -1));
    }
    private void closeReadingSelection() {
        if (readingSelection == null) return;
        ReadingSelection selection = readingSelection;
        readingSelection = null;
        if (selection.getParent() instanceof ViewGroup parent) parent.removeView(selection);
        if (root != null) root.setImportantForAccessibility(readerAccessibility);
    }
    private void copyPassage(Books.Book book, String passage) {
        ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(
                ClipData.newPlainText(title(book), passage));
        if (Build.VERSION.SDK_INT < 33) readerFeedback(tr("Текст скопирован", "Text copied"));
    }
    private SeekBar textSizeControl(LinearLayout parent, QuickTextDrag drag) {
        boolean wordSize = focus;
        boolean shortWindow = getResources().getConfiguration().screenHeightDp < 500;
        boolean sideBySide = shortWindow && getResources().getConfiguration().screenWidthDp >= 600;
        LinearLayout panel = sideBySide ? row() : column();
        String excerpt = tr("Время для новой истории. Откройте книгу и продолжайте читать в своём ритме.",
                "Time for a new story. Open a book and keep reading at your own pace.");
        if (current != null) {
            int start = Math.max(0, Math.min(anchor, current.text().length() - 160));
            String sample = current.text().substring(start, Math.min(current.text().length(), start + 320))
                    .replace("\uFFFC", "").replaceAll("\\s+", " ").trim();
            if (!sample.isBlank()) excerpt = sample;
        }
        if (wordSize && reading != null) excerpt = reading.words.get(position);
        String setting = wordSize ? "rsvpSize" : "size";
        int size = options.number(setting, wordSize ? DEFAULT_WORD_SIZE : prefs.getInt("typeSize", 21));
        TextView preview = label(excerpt, size, options.ink());
        preview.setTag("text-size-preview");
        preview.setTypeface(options.typeface(this));
        preview.setLineSpacing(0, options.number("line", 150) / 100f);
        preview.setMaxLines(1);
        preview.setEllipsize(TextUtils.TruncateAt.END); preview.setGravity(Gravity.CENTER_VERTICAL);
        preview.setPadding(dp(12), dp(8), dp(12), dp(8));
        preview.setBackground(shape(options.background(), 14));
        int previewHeight = dp(!shortWindow && getResources().getConfiguration().fontScale < 1.6f ? 64 : 96);
        panel.addView(preview, sideBySide ? new LinearLayout.LayoutParams(0, previewHeight, 1) : new LinearLayout.LayoutParams(-1, previewHeight));
        if (sideBySide) space(panel); else gap(panel, 12);
        LinearLayout controls = column();
        String sliderLabel = quickSizeLabel();
        String scope = shortWindow ? scopeLabel() : sliderLabel + " · " + scopeLabel();
        SeekBar slider = range(controls, sliderLabel,
                wordSize ? 24 : 10, wordSize ? 64 : 36, size, value -> {
            if (drag.cancelled) return;
            options.put(setting, value);
            persistOptions();
            if (pageReader != null) pageReader.applyTextSize(value);
            else if (body != null) {
                body.setTextSize(value);
                restoreAfterLayout();
            } else if (focusView != null) {
                focusView.previewSize = -1;
                focusView.invalidate();
            }
        }, value -> {
            preview.setTextSize(value);
            if (drag.active) drag.preview(value);
        }, scope);
        panel.addView(controls, sideBySide ? weight() : matchWrap());
        parent.addView(panel, matchWrap());
        return slider;
    }
    private String quickSizeLabel() {
        return focus ? tr("Размер слова", "Word size") : tr("Размер текста", "Text size");
    }
    private AlertDialog quickAppearance() {
        LinearLayout content = column();
        QuickTextDrag drag = new QuickTextDrag();
        SeekBar slider = textSizeControl(content, drag);
        ReaderDialogs sheet = dialogs().setTitle(tr("Оформление", "Appearance"))
                .undimmedSheet().setView(content).setNegativeButton(tr("Готово", "Done"), null);
        AlertDialog panel = sheet.create();
        LinearLayout themes = roomFor(330) ? row() : column();
        themes.setGravity(Gravity.CENTER);
        TextView caption = label(SettingsMenu.themes(this)[options.themeIndex()], 16, options.ink());
        themes.addView(caption, themes.getOrientation() == LinearLayout.HORIZONTAL ? weight() : matchWrap());
        themes.addView(themeSwatches(panel));
        content.addView(themes, matchWrap());
        gap(content, 12);
        Button all = button(tr("Все настройки чтения", "All reading settings"), true, () -> {
            panel.dismiss();
            settingsOverview();
            ReaderNavigation.enter(settingsScroll);
        });
        all.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, "settings", options.onAccent()), null, null, null);
        content.addView(all, matchWrap());
        panel.show();
        drag.bind(panel, slider);
        return panel;
    }
    private final class QuickTextDrag {
        private final Map<View, Integer> controls = new IdentityHashMap<>();
        private Drawable surface;
        private android.animation.ValueAnimator surfaceAnimation;
        private int originalSize, originalProgress, version;
        private boolean active, cancelled;

        void bind(AlertDialog dialog, SeekBar slider) {
            View panel = dialog.getWindow().getDecorView().findViewWithTag("dialog-panel");
            surface = panel.getBackground().mutate();
            for (View child = slider; child != panel && child.getParent() instanceof ViewGroup group; child = group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    View sibling = group.getChildAt(i);
                    if (sibling != child && sibling.getVisibility() == View.VISIBLE)
                        controls.put(sibling, sibling.getImportantForAccessibility());
                }
            }
            slider.setOnTouchListener((view, event) -> {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        originalSize = focus ? options.number("rsvpSize", DEFAULT_WORD_SIZE) : options.number("size", prefs.getInt("typeSize", 21));
                        originalProgress = slider.getProgress();
                        version = renderVersion;
                        active = true;
                        cancelled = false;
                        slider.getParent().requestDisallowInterceptTouchEvent(true);
                        showControls(false);
                    }
                    case MotionEvent.ACTION_UP -> end(false, slider);
                    case MotionEvent.ACTION_CANCEL -> end(true, slider);
                }
                return false;
            });
            dialog.setOnDismissListener(d -> {
                if (active) end(true, slider);
                if (surfaceAnimation != null) surfaceAnimation.cancel();
                for (View control : controls.keySet()) control.animate().cancel();
            });
        }

        private void end(boolean cancel, SeekBar slider) {
            if (!active) return;
            active = false;
            cancelled = cancel;
            if (cancel) {
                preview(originalSize);
                slider.setProgress(originalProgress);
                slider.post(() -> cancelled = false);
            }
            showControls(true);
        }

        void preview(int size) {
            if (renderVersion != version) return;
            if (pageReader != null) pageReader.previewTextSize(size);
            else if (body != null) {
                body.setTextSize(size);
                restoreAfterLayout(true);
            } else if (focusView != null) {
                focusView.previewSize = size;
                focusView.invalidate();
            }
        }

        private void showControls(boolean visible) {
            boolean animate = android.animation.ValueAnimator.areAnimatorsEnabled();
            int duration = visible ? 100 : 160;
            for (var entry : controls.entrySet()) {
                View control = entry.getKey();
                control.setImportantForAccessibility(visible ? entry.getValue() : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                control.animate().cancel();
                if (visible) control.setVisibility(View.VISIBLE);
                if (animate) {
                    control.animate().alpha(visible ? 1f : 0f).setDuration(duration).setInterpolator(ReaderNavigation.EASE_OUT)
                            .withEndAction(visible ? null : () -> control.setVisibility(View.INVISIBLE)).start();
                } else {
                    control.setAlpha(visible ? 1f : 0f);
                    if (!visible) control.setVisibility(View.INVISIBLE);
                }
            }
            if (surfaceAnimation != null) surfaceAnimation.cancel();
            int target = visible ? 255 : 0;
            if (animate) {
                surfaceAnimation = android.animation.ValueAnimator.ofInt(surface.getAlpha(), target);
                surfaceAnimation.setDuration(duration);
                surfaceAnimation.setInterpolator(ReaderNavigation.EASE_OUT);
                surfaceAnimation.addUpdateListener(frame -> surface.setAlpha((int) frame.getAnimatedValue()));
                surfaceAnimation.start();
            } else surface.setAlpha(target);
        }
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            updateTouchHeld = action == MotionEvent.ACTION_DOWN;
            queueUpdateOffer();
        }
        return super.dispatchTouchEvent(event);
    }
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        updateKeyHeld = event.getAction() == KeyEvent.ACTION_DOWN;
        queueUpdateOffer();
        if (current != null && !settingsOpen && !(getCurrentFocus() instanceof EditText)
                && event.hasNoModifiers() && (event.getKeyCode() == KeyEvent.KEYCODE_PAGE_DOWN || event.getKeyCode() == KeyEvent.KEYCODE_PAGE_UP)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                int direction = event.getKeyCode() == KeyEvent.KEYCODE_PAGE_DOWN ? 1 : -1;
                if (focus) seekSentence(direction); else if (textScroll != null || pageReader != null) turnPage(direction, false);
            }
            return true;
        }
        if (current != null && !focus && !settingsOpen && (textScroll != null || pageReader != null) && options.flag("volumePages", false)
                && (event.getKeyCode() == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || event.getKeyCode() == android.view.KeyEvent.KEYCODE_VOLUME_UP)) {
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0)
                turnPage(event.getKeyCode() == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1, false);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
    private void restoreAfterLayout() { restoreAfterLayout(false); }
    private void restoreAfterLayout(boolean sizePreview) {
        TextView text = body;
        int version = renderVersion, request = ++restoreRequest;
        restoring = true;
        // Async image sizing must finish layout before ScrollView restores/clamps its position.
        text.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (version != renderVersion || request != restoreRequest) {
                    text.getViewTreeObserver().removeOnPreDrawListener(this); return true;
                }
                if (text.getLayout() == null || text.length() == 0) return true;
                text.getViewTreeObserver().removeOnPreDrawListener(this);
                restoreAnchor();
                if (!sizePreview) {
                    readingViewportReady(textScroll);
                    loadVisiblePictures();
                }
                text.postOnAnimation(() -> {
                    if (version == renderVersion && request == restoreRequest) {
                        restoring = false;
                        if (!sizePreview) rebaseReadingPace(true);
                    }
                });
                return true;
            }
        });
        text.requestLayout();
    }
    private void restoreAnchor() {
        if (body == null || body.getLayout() == null || textScroll == null) return;
        int line = body.getLayout().getLineForOffset(Math.max(0, Math.min(anchor - textStart, body.length())));
        textScroll.scrollTo(0, anchor == 0 ? 0 : body.getLayout().getLineTop(line) + body.getPaddingTop());
    }
    private void turnPage(int direction, boolean button) {
        if (pageReader != null) {
            if (button && pageReader.isInTouchMode() && pageReader.ready()) pageReader.turn(direction);
            else pageReader.command(direction);
            return;
        }
        if (body == null || body.getLayout() == null) return;
        int height = Math.max(dp(48), textScroll.getHeight() - dp(24));
        int y = Math.max(0, textScroll.getScrollY() + direction * height - body.getPaddingTop());
        int line = body.getLayout().getLineForVertical(y);
        textScroll.scrollTo(0, body.getLayout().getLineTop(line) + body.getPaddingTop());
    }
    private int chapterIndex() { return chapterIndex(anchor); }
    private int chapterIndex(int offset) {
        int index = 0;
        for (int i = 0; i < current.chapters().size(); i++) {
            if (current.chapters().get(i).offset() <= offset) index = i;
        }
        return index;
    }
    private void loadReadingPace() {
        readingPace = new ReadingPace(prefs.getInt("pace.words", 0), prefs.getInt("pace.millis", 0));
    }
    private void rebaseReadingPace(boolean ready) {
        handler.removeCallbacks(sampleScrollPace);
        readingPace.restart(ready && canMeasureReading() ? position : -1, SystemClock.elapsedRealtime());
    }
    private boolean canMeasureReading() {
        return reading != null && !focus && !settingsOpen && controlsAnimation == null && hasWindowFocus();
    }
    private boolean measureReadingAdvance(boolean pageTurn) {
        if (!canMeasureReading() || bookTransition != null || !readingPace.advance(position, SystemClock.elapsedRealtime(), pageTurn)) return false;
        prefs.edit().putInt("pace.words", readingPace.words()).putInt("pace.millis", readingPace.millis()).apply();
        return true;
    }
    private void updateChapterLabel() {
        int index = chapterIndex();
        String book = title(current);
        String chapter = current.chapters().get(index).title();
        TextView bookTitle = header.findViewWithTag("reader-book-title");
        boolean showBookTitle = bookTitle != null && !book.equals(chapter);
        String chapterHeading = chapterHeading(index);
        if (bookTitle != null) bookTitle.setVisibility(showBookTitle ? View.VISIBLE : View.GONE);
        chapterLabel.setText(showBookTitle || bookTitle == null ? chapterHeading : book);
        chapterLabel.setTextColor(showBookTitle ? options.muted() : options.ink());
        chapterLabel.setTextSize(showBookTitle || bookTitle == null ? 14 : 16);
        chapterLabel.setMaxLines(!showBookTitle && bookTitle != null && getResources().getConfiguration().fontScale >= 1.6f ? 2 : 1);
        chapterLabel.setTypeface(showBookTitle ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
        ((View) chapterLabel.getParent()).setContentDescription(tr("Оглавление: ", "Contents: ") + book
                + (book.equals(chapter) ? "" : " · " + chapterHeading));
    }
    private String chapterHeading(int index) {
        String chapter = current.chapters().get(index).title();
        int number = index + 1;
        return chapter.equals(current.title() + " · " + number) ? tr("Глава ", "Chapter ") + number : chapter;
    }
    private int firstWordAtOrAfter(int offset) {
        int word = Collections.binarySearch(reading.offsets, offset);
        return word >= 0 ? word : -word - 1;
    }
    private int chapterWordsLeft() {
        int chapter = chapterIndex();
        int end = chapter + 1 < current.chapters().size() ? current.chapters().get(chapter + 1).offset() : current.text().length();
        int boundary = firstWordAtOrAfter(end);
        return boundary - position;
    }
    private void updateTextProgress() {
        if (counter == null || current == null) return;
        if (pageReader != null && previousPageButton != null && nextPageButton != null) {
            boolean laidOut = pageReader.end() > pageReader.start();
            previousPageButton.setEnabled(laidOut && pageReader.start() > 0);
            nextPageButton.setEnabled(laidOut && pageReader.end() < current.text().length());
        }
        int percent = (int) (100L * anchor / Math.max(1, current.text().length() - 1));
        int minutes = readingPace.minutesLeft(chapterWordsLeft());
        String progress = percent + "%  ·  " + tr("≈ " + minutes + " мин до конца главы", "≈ " + minutes + " min left in chapter");
        var configuration = getResources().getConfiguration();
        boolean shortStatus = textProgress == null && (!options.flag("pages", false) || configuration.screenHeightDp < 400
                || configuration.screenWidthDp < 600 || configuration.fontScale >= 1.6f);
        counter.setText(shortStatus ? percent + "%  ·  " + tr("≈ " + minutes + " мин", "≈ " + minutes + " min") : progress);
        if (textProgress != null) {
            textProgress.setProgress(percent);
            if (counter.getParent() instanceof View line && line.getParent() instanceof View summary)
                summary.setContentDescription(progress + ". " + tr("Перейти к позиции", "Go to position"));
        }
        counter.setContentDescription(progress);
        if (chapterLabel != null) updateChapterLabel();
    }
    private void cancelControlsAnimation() {
        if (controlsAnimation == null) return;
        controlsAnimation.removeAllListeners();
        controlsAnimation.cancel();
        controlsAnimation = null;
    }
    private void setControlsAlpha(float alpha) {
        header.setAlpha(alpha);
        if (footer != null) footer.setAlpha(alpha);
    }
    private final Rect scrollClip = new Rect();
    private void animateReadingPanels(float alpha) {
        int top = header.getMeasuredHeight();
        int bottom = footer.getMeasuredHeight() + ((LinearLayout.LayoutParams) footer.getLayoutParams()).topMargin;
        header.setTranslationY(-top * (1f - alpha));
        footer.setTranslationY(bottom * (1f - alpha));
        if (pageReader != null) {
            pageReader.panelProgress(alpha, top, bottom);
        } else {
            // The bounded TextView already contains the extra lines. Reveal them without
            // changing the ScrollView's measured size until the panels settle.
            int full = root.getHeight() - root.getPaddingTop() - root.getPaddingBottom();
            scrollClip.set(0, 0, textScroll.getWidth(), Math.max(0, full - Math.round((top + bottom) * alpha)));
            textScroll.setTranslationY(header.getTranslationY());
            textScroll.setClipBounds(scrollClip);
        }
    }
    private void finishReadingPanels(boolean hidden) {
        if (pageReader != null) pageReader.finishPanels(hidden);
        if (textScroll != null) {
            textScroll.setTranslationY(0);
            textScroll.setClipBounds(null);
            textScroll.setClipChildren(true);
            textScroll.setClipToPadding(true);
            root.setClipChildren(true);
        }
    }
    private void setFullscreen(boolean enabled) { setFullscreen(enabled, true); }
    private void setFullscreen(boolean enabled, boolean motion) {
        boolean changed = fullscreen != enabled;
        if (changed) rebaseReadingPace(true);
        fullscreen = enabled;
        if (header == null || current == null) return;
        cancelControlsAnimation();
        float from = header.getAlpha(), to = enabled ? 0f : 1f;
        int accessibility = enabled ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_NO;
        header.setImportantForAccessibility(accessibility);
        if (footer != null) footer.setImportantForAccessibility(accessibility);
        int hidden = focus ? View.INVISIBLE : View.GONE;
        if (motion && changed && root.isLaidOut() && from != to && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            if (textScroll != null || pageReader != null) {
                // After a rebuild in fullscreen, the hidden panels have never been measured.
                if (header.getMeasuredHeight() == 0) {
                    int width = View.MeasureSpec.makeMeasureSpec(root.getWidth() - root.getPaddingLeft() - root.getPaddingRight(), View.MeasureSpec.EXACTLY);
                    int height = View.MeasureSpec.makeMeasureSpec(root.getHeight() - root.getPaddingTop() - root.getPaddingBottom(), View.MeasureSpec.AT_MOST);
                    header.measure(width, height);
                    footer.measure(width, height);
                }
                if (textScroll != null) {
                    root.setClipChildren(false);
                    textScroll.setClipChildren(false);
                    textScroll.setClipToPadding(false);
                }
                animateReadingPanels(from);
            }
            header.setVisibility(View.VISIBLE);
            if (footer != null) footer.setVisibility(View.VISIBLE);
            android.animation.ValueAnimator animation = android.animation.ValueAnimator.ofFloat(from, to);
            controlsAnimation = animation;
            animation.setDuration(Math.max(1, Math.round(200 * Math.abs(to - from))));
            animation.setInterpolator(ReaderNavigation.EASE_OUT);
            animation.addUpdateListener(frame -> {
                float alpha = (float) frame.getAnimatedValue();
                setControlsAlpha(alpha);
                if (pageReader != null || textScroll != null) animateReadingPanels(alpha);
            });
            animation.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animator) {
                    if (controlsAnimation != animation) return;
                    controlsAnimation = null;
                    header.setVisibility(enabled ? hidden : View.VISIBLE);
                    if (footer != null) footer.setVisibility(enabled ? hidden : View.VISIBLE);
                    finishReadingPanels(enabled);
                }
            });
            animation.start();
        } else {
            setControlsAlpha(to);
            header.setTranslationY(0);
            if (footer != null) footer.setTranslationY(0);
            finishReadingPanels(enabled);
            header.setVisibility(enabled ? hidden : View.VISIBLE);
            if (footer != null) footer.setVisibility(enabled ? hidden : View.VISIBLE);
        }
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (options.light()) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 27 && options.light()) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if (enabled) flags |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }
    private void readerMenu() {
        pause();
        List<String> items = new ArrayList<>(List.of(tr("Поиск в книге", "Search book"), tr("Закладки и цитаты", "Bookmarks & quotes"),
                readingThemeAction(), tr("Настройки чтения", "Reading settings")));
        if (!focus && !reading.words.isEmpty() && getResources().getConfiguration().screenHeightDp < 400)
            items.add(getString(R.string.rsvp_action));
        dialogs().setTitle(tr("Чтение", "Reading")).setItemsWithOrigin(items.toArray(new String[0]), -1, (index, origin) -> {
            switch (index) {
                case 0 -> searchBook();
                case 1 -> bookmarks();
                case 2 -> toggleReadingTheme(origin);
                case 3 -> {
                    settingsY = 0;
                    settingsOverview();
                    ReaderNavigation.enter(settingsScroll);
                }
                case 4 -> startWordMode();
            }
        }).show();
    }
    private void jump(int offset) {
        pause();
        anchor = Math.min(current.text().length() - 1, Math.max(0, offset));
        position = reading.wordAt(anchor);
        reader();
    }
    private void contents() {
        Books.Book book = current;
        List<Books.Chapter> chapters = book.chapters();
        int selected = chapterIndex();
        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = column();
        panel.setTag("chapter-sheet");
        ReaderDialogs style = dialogs();
        panel.setBackground(style.sheetSurface());
        panel.setPadding(dp(20), dp(10), dp(20), dp(18));
        LinearLayout heading = row();
        LinearLayout names = column();
        TextView title = label(tr("Оглавление", "Contents"), 22, options.ink());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        names.addView(title);
        TextView subtitle = label(title(book), 12, options.muted());
        subtitle.setMaxLines(2);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(subtitle);
        heading.addView(names, weight());
        heading.addView(ReaderNavigation.readingItem(this, options, tr("Закрыть", "Close"), "close", sheet::dismiss),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        panel.addView(heading, matchWrap());
        gap(panel, 10);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return chapters.size(); }
            @Override public Books.Chapter getItem(int index) { return chapters.get(index); }
            @Override public long getItemId(int index) { return index; }
            @Override public View getView(int index, View recycled, ViewGroup parent) {
                boolean active = index == selected;
                LinearLayout line = row();
                line.setPaddingRelative(dp(12), dp(6), dp(12), dp(6));
                line.setMinimumHeight(dp(56));
                line.setBackground(options.tonalFeedback(shape(active ? options.selection() : Color.TRANSPARENT, 14),
                        getResources().getDisplayMetrics().density));
                ImageView icon = new ImageView(MainActivity.this);
                icon.setImageDrawable(new ReaderIcon(MainActivity.this, "page", options.accent()));
                icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                line.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
                space(line);
                LinearLayout caption = column();
                TextView name = label(getItem(index).title(), 14, options.ink());
                name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                caption.addView(name);
                TextView number = label(tr("Глава ", "Chapter ") + (index + 1)
                        + (active ? tr(" · текущая", " · current") : ""), 12, options.muted());
                caption.addView(number);
                line.addView(caption, weight());
                if (active) {
                    space(line);
                    ImageView check = new ImageView(MainActivity.this);
                    check.setImageDrawable(new ReaderIcon(MainActivity.this, "check", options.accent()));
                    check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    line.addView(check, new LinearLayout.LayoutParams(dp(20), dp(20)));
                    line.setTag("current-chapter");
                }
                return line;
            }
        });
        list.setOnItemClickListener((parent, view, index, id) -> {
            sheet.dismiss();
            if (current == book) jump(chapters.get(index).offset());
        });
        panel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        sheet.setContentView(panel);
        Window window = sheet.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(.52f);
            int height = dp(Math.min(488, getResources().getConfiguration().screenHeightDp - 24));
            style.configureSheet(window, panel, height, true);
        }
        sheet.show();
        if (selected > 0) list.setSelection(Math.max(0, selected - 1));
        style.animateSheet(panel);
    }
    private void searchBook() {
        LinearLayout content = column();
        EditText search = labeledField(content, tr("Найти текст", "Find text"), "");
        TextView resultCount = label(tr("Введите слово или фразу", "Enter a word or phrase"), 14, options.muted());
        content.addView(resultCount);
        ListView results = new ListView(this);
        results.setSelector(new ColorDrawable(Color.TRANSPARENT));
        results.setDivider(new ColorDrawable(options.surface()));
        results.setDividerHeight(dp(8));
        results.setVisibility(View.GONE);
        content.addView(results, new LinearLayout.LayoutParams(-1, dp(220)));
        AlertDialog dialog = dialogs().setTitle(tr("Поиск в книге", "Search book")).setView(content)
                .setNegativeButton(android.R.string.cancel, null).create();
        Runnable[] pending = {null};
        int[] generation = {0};
        search.addTextChangedListener(watcher(() -> {
            if (pending[0] != null) handler.removeCallbacks(pending[0]);
            int request = ++generation[0];
            String needle = search.getText().toString();
            String haystack = current.text();
            pending[0] = () -> worker.execute(() -> {
                List<Integer> offsets = new ArrayList<>();
                List<String> snippets = new ArrayList<>();
                if (!needle.isEmpty()) {
                    java.util.regex.Matcher matches = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(needle),
                            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE).matcher(haystack);
                    while (matches.find() && offsets.size() < 200) {
                        offsets.add(matches.start());
                        snippets.add(haystack.substring(Math.max(0, matches.start() - 24), Math.min(haystack.length(), matches.end() + 55)).replace('\n', ' '));
                    }
                }
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || request != generation[0]) return;
                    results.setVisibility(needle.isEmpty() || offsets.isEmpty() ? View.GONE : View.VISIBLE);
                    resultCount.setText(needle.isEmpty() ? tr("Введите слово или фразу", "Enter a word or phrase")
                            : offsets.isEmpty() ? tr("Совпадений нет", "No matches")
                            : offsets.size() == 200 ? tr("Первые 200 совпадений", "First 200 matches")
                            : tr("Найдено: ", "Matches: ") + offsets.size());
                    results.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, snippets) {
                        @Override public View getView(int position, View convert, android.view.ViewGroup parent) {
                            TextView view = convert instanceof TextView label ? label : label("", 16, options.ink());
                            view.setText(getItem(position));
                            view.setPadding(dp(12), dp(12), dp(12), dp(12));
                            view.setMinHeight(dp(48));
                            view.setBackground(feedback(shape(options.background(), 12)));
                            return view;
                        }
                    });
                    results.setOnItemClickListener((parent, view, index, id) -> {
                        if (index < offsets.size()) { dialog.dismiss(); jump(offsets.get(index)); }
                    });
                });
            });
            handler.postDelayed(pending[0], 180);
        }));
        dialog.setOnDismissListener(d -> { generation[0]++; if (pending[0] != null) handler.removeCallbacks(pending[0]); });
        dialog.show();
    }
    private void readerFeedback(String text) {
        FrameLayout host = findViewById(android.R.id.content);
        TextView previous = host.findViewWithTag("reader-feedback");
        if (previous != null) host.removeView(previous);
        TextView status = label("", 14, options.ink());
        status.setTag("reader-feedback");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(dp(16), dp(10), dp(16), dp(10));
        status.setBackground(ReaderNavigation.panel(this, options));
        var placement = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        int bottom = footer != null && footer.isShown() ? root.getHeight() - footer.getTop() : root.getPaddingBottom();
        placement.setMargins(dp(16), 0, dp(16), bottom + dp(8));
        host.addView(status, placement);
        status.setText(text);
        status.postDelayed(() -> host.removeView(status), LibraryNotice.duration(this, false));
    }
    private JSONArray bookmarkData() {
        try { return new JSONArray(prefs.getString(key(current, "bookmarks"), "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }
    private void addBookmark() { addBookmark(anchor, anchor); }
    private void addBookmark(int start, int end) {
        LinearLayout content = column();
        EditText note = labeledField(content, tr("Заметка (необязательно)", "Note (optional)"), "");
        dialogs().setTitle(tr("Добавить закладку", "Add bookmark")).setView(content)
                .setProminentAction().pinActions()
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(tr("Сохранить", "Save"), (d, which) -> {
                    JSONArray data = bookmarkData();
                    try {
                        data.put(new JSONObject().put("offset", start).put("end", end).put("note", note.getText().toString())
                                .put("excerpt", current.text().substring(start, Math.min(end > start ? end : start + 90, Math.min(start + 300, current.text().length()))).replace('\n', ' ')));
                        prefs.edit().putString(key(current, "bookmarks"), data.toString()).apply();
                        if (end > start) applyReadingText();
                        readerFeedback(end > start ? tr("Цитата сохранена", "Quote saved") : tr("Закладка добавлена", "Bookmark added"));
                    } catch (Exception e) { message(tr("Ошибка сохранения", "Save failed"), e.toString()); }
                }).show();
    }
    private void bookmarks() {
        JSONArray data = bookmarkData();
        ReaderDialogs list = dialogs().setTitle(tr("Закладки и цитаты", "Bookmarks & quotes"))
                .pinActions().setProminentAction()
                .setPositiveButton(tr("Добавить закладку", "Add bookmark"), (d, which) -> addBookmark());
        if (data.length() == 0) {
            list.setMessage(tr("Здесь появятся закладки и сохранённые цитаты.", "Your bookmarks and saved quotes will appear here.")).show();
            return;
        }
        String[] names = new String[data.length()];
        for (int i = 0; i < names.length; i++) {
            JSONObject item = data.optJSONObject(i);
            names[i] = item.optString("note") + "\n" + item.optString("excerpt");
        }
        list.setItems(names, (d, index) -> {
            JSONObject item = data.optJSONObject(index);
            dialogs().setMessage(names[index]).setPositiveButton(tr("Перейти", "Go to"), (dialog, which) -> jump(item.optInt("offset")))
                    .setNeutralButton(tr("Редактировать", "Edit"), (dialog, which) -> {
                        LinearLayout fields = column();
                        EditText note = labeledField(fields, tr("Заметка", "Note"), item.optString("note"));
                        dialogs().setView(fields).setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(tr("Сохранить", "Save"), (edit, value) -> {
                                    try {
                                        item.put("note", note.getText().toString());
                                        prefs.edit().putString(key(current, "bookmarks"), data.toString()).apply();
                                        readerFeedback(tr("Заметка сохранена", "Note saved"));
                                    }
                                    catch (Exception e) { message(tr("Ошибка", "Error"), e.toString()); }
                                }).show();
                    }).setNegativeButton(tr("Удалить", "Delete"), (dialog, which) -> {
                        data.remove(index); prefs.edit().putString(key(current, "bookmarks"), data.toString()).apply();
                        applyReadingText();
                        readerFeedback(item.optInt("end") > item.optInt("offset")
                                ? tr("Цитата удалена", "Quote deleted") : tr("Закладка удалена", "Bookmark deleted"));
                    }).show();
        }).show();
    }
    private long wordDelay() {
        return wordDelay(reading.words.get(position));
    }
    private long wordDelay(String word) {
        double base = 60000.0 / speed;
        double delay = base;
        if (options.flag("punctuation", true)) delay += (ReadingText.delay(word, speed) - base) * options.number("pauseStrength", 100) / 100.0;
        if (options.flag("longWords", true) && word.codePointCount(0, word.length()) > 9) delay *= options.number("longPause", 135) / 100.0;
        return (long) delay;
    }
    private void startWordMode() {
        focus = true;
        reader();
        ReaderNavigation.enter(root.findViewWithTag("word-mode-content"));
    }
    private void focusScreen() {
        footer = null;
        var config = getResources().getConfiguration();
        boolean sideBySide = config.screenHeightDp < 480 && config.screenWidthDp >= 640;
        boolean tall = config.screenHeightDp >= 780 && config.fontScale < 1.6f;
        LinearLayout top = row();
        top.addView(ReaderNavigation.readingItem(this, options, getString(R.string.back_to_text), "back", this::returnToText),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout names = column();
        TextView mode = label(tr("Чтение по слову", "One word at a time"), sideBySide ? 18 : 22, options.ink());
        mode.setTypeface(Typeface.DEFAULT_BOLD);
        mode.setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 28) mode.setAccessibilityHeading(true);
        names.addView(mode);
        TextView title = label(title(current), 12, options.muted());
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(title);
        top.addView(names, weight());
        top.addView(ReaderNavigation.readingItem(this, options, tr("Настройки RSVP", "RSVP settings"), "settings",
                () -> settings(true)), new LinearLayout.LayoutParams(dp(48), dp(48)));
        if (tall) header.setPadding(0, dp(24), 0, 0);
        header.addView(top, matchWrap());
        root.addView(header, matchWrap());

        ScrollView scroll = new ScrollView(this);
        scroll.setTag("word-mode-content");
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = column();
        LinearLayout stage = sideBySide ? row() : content;
        scroll.addView(stage);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout wordPanel = focusCard(24, 24, 12, 22);
        if (sideBySide) {
            stage.setGravity(Gravity.TOP);
            stage.addView(wordPanel, weight());
            space(stage);
            stage.addView(content, weight());
        } else {
            gap(content, tall ? 48 : 16);
            content.addView(wordPanel, matchWrap());
            gap(content, 12);
        }
        focusChapter = focusLabel(12, options.muted(), true);
        focusChapter.setMinHeight(dp(48));
        focusChapter.setMaxLines(2);
        focusChapter.setEllipsize(TextUtils.TruncateAt.END);
        focusChapter.setBackground(feedback(shape(options.surface(), 12)));
        focusChapter.setFocusable(true);
        focusChapter.setOnClickListener(v -> { pause(); contents(); });
        wordPanel.addView(focusChapter, matchWrap());
        focusView = new FocusView();
        wordPanel.addView(focusView, new LinearLayout.LayoutParams(-1, dp(tall ? 138 : 118)));
        focusView.setOnClickListener(v -> setFullscreen(!fullscreen, v.isInTouchMode()));
        focusView.setOnLongClickListener(v -> {
            pause();
            paragraphActions(reading.offsets.get(position));
            return true;
        });
        counter = focusLabel(12, options.muted(), false);
        wordPanel.addView(counter, matchWrap());
        gap(wordPanel, 10);
        focusMeter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        focusMeter.setProgressDrawable(focusTrack());
        focusMeter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        wordPanel.addView(focusMeter, new LinearLayout.LayoutParams(-1, dp(4)));

        LinearLayout pace = focusCard(20, 16, 12, 20);
        LinearLayout tempo = row();
        focusSlower = focusSpeedButton(-20);
        tempo.addView(focusSlower);
        LinearLayout speedLabels = column();
        TextView paceLabel = focusLabel(13, options.muted(), true);
        paceLabel.setText(tr("Темп", "Pace"));
        speedLabels.addView(paceLabel, matchWrap());
        gap(speedLabels, 4);
        focusSpeed = focusLabel(28, options.ink(), true);
        focusSpeed.setTypeface(Typeface.DEFAULT_BOLD);
        speedLabels.addView(focusSpeed, matchWrap());
        gap(speedLabels, 6);
        TextView units = focusLabel(12, options.muted(), false);
        units.setText(tr("слов в минуту", "words per minute"));
        speedLabels.addView(units, matchWrap());
        tempo.addView(speedLabels, weight());
        focusFaster = focusSpeedButton(20);
        tempo.addView(focusFaster);
        pace.addView(tempo, matchWrap());
        updateFocusSpeed();
        content.addView(pace, matchWrap());
        gap(content, 16);
        play = button(getString(R.string.start), options.onAccent(), options.accent(), 16, this::togglePlayback);
        play.setTextSize(14);
        play.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        play.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> centerFocusIcon(play));
        content.addView(play, matchWrap());
        gap(content, 16);
        addFocusNavigation(content, config.fontScale >= 1.6f && (config.screenWidthDp < 480 || sideBySide));
        updateFocus();
    }
    private LinearLayout focusCard(int radius, int horizontal, int top, int bottom) {
        LinearLayout card = column();
        GradientDrawable surface = shape(options.surface(), radius);
        surface.setStroke(dp(1), options.subtleOutline());
        card.setBackground(surface);
        card.setPadding(dp(horizontal), dp(top), dp(horizontal), dp(bottom));
        return card;
    }
    private TextView focusLabel(int size, int color, boolean medium) {
        TextView text = label("", size, color);
        text.setGravity(Gravity.CENTER);
        text.setIncludeFontPadding(false);
        if (medium) text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }
    private Button focusSpeedButton(int delta) {
        Button button = button(delta < 0 ? "−" : "+", options.ink(), options.surfaceHigh(), 16, () -> {
            speed = Math.max(100, Math.min(900, speed + delta));
            options.put("speed", speed);
            persistOptions();
            updateFocusSpeed();
        });
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setContentDescription(delta < 0 ? tr("Уменьшить темп", "Decrease pace") : tr("Увеличить темп", "Increase pace"));
        return button;
    }
    private void updateFocusSpeed() {
        focusSpeed.setText(String.valueOf(speed));
        focusSlower.setEnabled(speed > 100);
        focusFaster.setEnabled(speed < 900);
    }
    private void addFocusNavigation(LinearLayout content, boolean stacked) {
        LinearLayout navigation = focusCard(18, 14, 14, 16);
        navigation.setTag("rsvp-navigation");
        LinearLayout title = row();
        String positionLabel = tr("Позиция в главе", "Position in chapter");
        TextView caption = focusLabel(15, options.ink(), true);
        caption.setText(positionLabel);
        caption.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.addView(caption, weight());
        space(title);
        focusPercent = focusLabel(12, options.muted(), false);
        title.addView(focusPercent);
        navigation.addView(title, matchWrap());
        gap(navigation, 2);

        progress = new SeekBar(this);
        progress.setTag("rsvp-chapter-seek");
        progress.setProgressDrawable(focusTrack());
        progress.setSplitTrack(false);
        progress.setBackground(feedback(shape(options.surface(), 12)));
        progress.setPadding(dp(9), 0, dp(9), 0);
        GradientDrawable thumb = shape(options.accent(), 9);
        thumb.setSize(dp(18), dp(18));
        progress.setThumb(thumb);
        progress.setThumbOffset(dp(9));
        progress.setContentDescription(positionLabel);
        progress.setOnSeekBarChangeListener(seekListener(value -> {
            pause(); position = focusChapterStart + value; anchor = reading.offsets.get(position); updateFocus(); save();
        }));
        navigation.addView(progress, new LinearLayout.LayoutParams(-1, dp(48)));

        focusActions(navigation, stacked, focusAction(tr("−10 слов", "−10 words"), null, () -> seekWords(-10)),
                focusAction(tr("+10 слов", "+10 words"), null, () -> seekWords(10)));
        gap(navigation, 8);
        focusActions(navigation, stacked, focusAction(tr("Пред. фраза", "Prev. sentence"), "back", () -> seekSentence(-1)),
                focusAction(tr("След. фраза", "Next sentence"), "forward", () -> seekSentence(1)));
        content.addView(navigation, matchWrap());
    }
    private Button focusAction(String text, String icon, Runnable click) {
        int color = options.onSelection();
        Button action = button(text, color, options.selection(), 16, click);
        action.setTextSize(14);
        action.setPaddingRelative(dp(8), dp(8), dp(8), dp(8));
        if (icon != null) {
            action.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            action.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, icon, color), null, null, null);
            action.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> centerFocusIcon(action));
        }
        return action;
    }
    private void focusActions(LinearLayout parent, boolean stacked, Button first, Button second) {
        if (stacked) {
            parent.addView(first, matchWrap());
            gap(parent, 8);
            parent.addView(second, matchWrap());
        } else {
            LinearLayout actions = row();
            actions.addView(first, weight());
            space(actions);
            actions.addView(second, weight());
            parent.addView(actions, matchWrap());
        }
    }
    private Drawable focusTrack() {
        LayerDrawable track = new LayerDrawable(new Drawable[]{shape(options.surfaceHigh(), 2),
                new ScaleDrawable(shape(options.accent(), 2), Gravity.START, 1f, -1f)});
        track.setId(0, android.R.id.background);
        track.setId(1, android.R.id.progress);
        track.setLayerHeight(0, dp(4));
        track.setLayerHeight(1, dp(4));
        track.setLayerGravity(0, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        track.setLayerGravity(1, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        return track;
    }
    private void togglePlayback() {
        if (playing) { pause(); updateFocus(); return; }
        if (position >= reading.words.size() - 1) { position = 0; anchor = 0; }
        playing = true;
        countdown = options.flag("countdown", true) ? 3 : 0;
        playbackLabel(R.string.pause);
        applyWindow(); updateFocus();
        handler.postDelayed(tick, countdown > 0 ? 700 : wordDelay());
    }
    private void seekWords(int delta) {
        pause();
        position = Math.max(0, Math.min(reading.words.size() - 1, position + delta));
        anchor = reading.offsets.get(position);
        updateFocus(); save();
    }
    private void seekSentence(int direction) {
        pause();
        int next = position;
        if (direction > 0) {
            while (next < reading.words.size() - 1 && !sentenceEnd(reading.words.get(next))) next++;
            next = Math.min(reading.words.size() - 1, next + 1);
        } else {
            next = Math.max(0, next - 2);
            while (next > 0 && !sentenceEnd(reading.words.get(next))) next--;
            if (next > 0) next++;
        }
        position = next; anchor = reading.offsets.get(position); updateFocus(); save();
    }
    private boolean sentenceEnd(String word) { return word.matches(".*[.!?…][”’\"»)]*$"); }
    private void updateFocus() {
        if (focusView == null || reading == null) return;
        focusView.invalidate();
        focusView.setContentDescription(reading.words.get(position));
        int chapter = chapterIndex(reading.offsets.get(position));
        String numbered = tr("Глава ", "Chapter ") + (chapter + 1);
        String name = chapterHeading(chapter);
        String heading = numbered.equals(name) || title(current).equals(name) ? numbered : numbered + " · " + name;
        if (!heading.contentEquals(focusChapter.getText())) {
            focusChapter.setText(heading);
            focusChapter.setContentDescription(tr("Оглавление: ", "Contents: ") + heading);
        }
        List<Books.Chapter> chapters = current.chapters();
        focusChapterStart = chapter == 0 ? 0 : firstWordAtOrAfter(chapters.get(chapter).offset());
        int end = chapter + 1 < chapters.size() ? firstWordAtOrAfter(chapters.get(chapter + 1).offset()) : reading.words.size();
        int total = end - focusChapterStart;
        int index = position - focusChapterStart;
        int ordinal = index + 1;
        counter.setText(tr("Слово " + ordinal + " из " + total, "Word " + ordinal + " of " + total));
        focusPercent.setText(Math.round(100f * ordinal / total) + "%");
        focusMeter.setMax(total);
        focusMeter.setProgress(ordinal);
        progress.setMax(total - 1);
        progress.setProgress(index);
        progress.setEnabled(total > 1);
        if (!playing && position == reading.words.size() - 1) playbackLabel(R.string.restart);
    }
    private void persistOptions() {
        String destination = current != null && prefs.contains("options." + current.id()) ? "options." + current.id() : "options";
        prefs.edit().putString(destination, options.values.toString()).apply();
        if (settingsMenu != null) settingsMenu.refresh(settingsOverview ? Section.TEXT : settingsSection);
    }
    private void changedOptions() {
        persistOptions();
        if (settingsOpen) {
            rememberSettingsScroll();
            restoreSettingsPage();
        } else if (current != null && reading != null) reader(); else library();
    }
    private void rememberSettingsScroll() {
        if (settingsIndex != null) settingsOverviewY = settingsIndex.getScrollY();
        if (settingsScroll != null && settingsScroll != settingsIndex) settingsY = settingsScroll.getScrollY();
    }

    private void restoreSettingsPage() {
        if (current != null) pause();
        else {
            options = ReaderOptions.load(prefs, null);
            speed = options.number("speed", prefs.getInt("speed", 300));
        }
        settingsOpen = true;
        restoreSettings = fullscreen = false;
        shell();
        settingsMenu = new SettingsMenu(this, options, prefs, this::openSettingsSection);
        boolean split = SettingsMenu.split(this);
        boolean showIndex = settingsOverview || split;
        boolean showDetail = !settingsOverview || split;
        LinearLayout panes = split ? row() : root;
        if (split) root.addView(panes, new LinearLayout.LayoutParams(-1, 0, 1));
        settingsIndex = null;
        if (showIndex) {
            LinearLayout index = split ? column() : root;
            if (split) panes.addView(index, new LinearLayout.LayoutParams(0, -1, .95f));
            settingsHeader(index, current == null ? getString(R.string.settings) : tr("Настройки чтения", "Reading settings"),
                    current != null ? this::closeSettings : null, false);
            settingsIndex = settingsViewport();
            index.addView(settingsIndex, new LinearLayout.LayoutParams(-1, 0, 1));
            LinearLayout page = settingsPage(settingsIndex);
            if (current != null) bookSettingsScope(page);
            if (!split) quickSettings(page);
            settingsMenu.populate(page, current == null, split ? settingsSection : null);
            if (current != null && !split) {
                gap(page, 16);
                page.addView(button(tr("Вернуться к чтению", "Return to reading"), options.accent(),
                        options.selection(), 16, this::closeSettings), matchWrap());
            }
            restoreScroll(settingsIndex, settingsOverviewY);
            settingsScroll = settingsIndex;
        }
        if (showDetail) {
            LinearLayout detail = split ? column() : root;
            if (split) {
                View divider = new View(this);
                divider.setBackgroundColor(options.subtleOutline());
                var params = new LinearLayout.LayoutParams(dp(1), -1);
                params.setMargins(dp(16), dp(12), dp(16), dp(12));
                panes.addView(divider, params);
                panes.addView(detail, new LinearLayout.LayoutParams(0, -1, 1));
            }
            settingsHeader(detail, settingsMenu.title(settingsSection),
                    !split || settingsSection == Section.PAUSES ? this::back : null, true);
            settingsScroll = settingsViewport();
            TextView sample = settingsSection == Section.LAYOUT || settingsSection == Section.TEXT
                    ? label("", textSize(), options.ink()) : null;
            if (sample == null) detail.addView(settingsScroll, new LinearLayout.LayoutParams(-1, 0, 1));
            else previewPane(detail, sample);
            LinearLayout page = settingsPage(settingsScroll);
            switch (settingsSection) {
                case TEXT -> fontSettings(page, sample);
                case LAYOUT -> paragraphSettings(page, sample);
                case PAGING -> pagingSettings(page);
                case DISPLAY -> displaySettings(page);
                case RSVP -> rsvpSettings(page);
                case PAUSES -> pauseSettings(page);
                case LIBRARY -> librarySettings(page);
                case UPDATES -> throw new IllegalStateException("Updates have a dedicated activity");
            }
            restoreScroll(settingsScroll, settingsY);
        }
        if (showIndex && current == null)
            ReaderNavigation.add(root, split ? panes : settingsIndex, settingsIndex, options, ReaderNavigation.Tab.SETTINGS, this::navigate);
    }

    private void settingsOverview() {
        if (!settingsOpen || settingsIndex == null) settingsOverviewY = 0;
        settingsSection = Section.TEXT;
        settingsY = 0;
        settingsOverview = true;
        settingsFromOverview = false;
        restoreSettingsPage();
    }

    private void settings(boolean rsvp) {
        settingsFromOverview = false;
        settingsOverviewY = 0;
        showSection(rsvp ? Section.RSVP : Section.TEXT, 0);
    }

    private void openSettingsSection(Section section) {
        rememberSettingsScroll();
        if (section == Section.UPDATES) {
            startActivityForResult(new Intent(this, UpdateActivity.class), UPDATE_SETTINGS_REQUEST);
            return;
        }
        if (section == Section.PAUSES) rsvpScrollY = settingsY;
        else settingsFromOverview = true;
        showSection(section, 0);
    }

    private void showSection(Section section, int scroll) {
        settingsOverview = false;
        settingsSection = section;
        settingsY = scroll;
        restoreSettingsPage();
        ReaderNavigation.enter(settingsScroll);
    }

    private void closeSettings() {
        settingsOpen = settingsOverview = settingsFromOverview = false;
        settingsY = settingsOverviewY = 0;
        if (current != null) reader(); else library();
    }

    private String scopeLabel() {
        return current != null && prefs.contains(key(current, "options"))
                ? tr("Только для этой книги", "This book only") : tr("Все книги", "All books");
    }

    private void settingsHeader(LinearLayout host, String title, Runnable backAction, boolean detail) {
        LinearLayout top = row();
        boolean compact = getResources().getConfiguration().screenHeightDp < 500;
        top.setMinimumHeight(dp(compact ? 48 : detail ? 72 : 56));
        if (backAction != null) {
            var back = new LinearLayout.LayoutParams(dp(48), dp(48));
            top.addView(readerAction("back", tr("Назад", "Back"), backAction), back);
            space(top);
        }
        LinearLayout titles = column();
        TextView heading = label(title, compact ? 21 : detail || backAction != null ? 25 : 30, options.ink());
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setMaxLines(compact ? 1 : 2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        titles.addView(heading);
        if (detail && !compact && settingsSection != Section.LIBRARY)
            titles.addView(label(scopeLabel(), 14, options.muted()));
        top.addView(titles, weight());
        var header = matchWrap();
        if (detail && backAction != null && !SettingsMenu.split(this)) header.setMarginStart(-dp(8));
        host.addView(top, header);
    }

    private ScrollView settingsViewport() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        return scroll;
    }

    private LinearLayout settingsPage(ScrollView scroll) {
        LinearLayout page = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = Math.min(MeasureSpec.getSize(widthSpec), dp(MjDimensions.CONTENT_MAX_WIDTH_DP));
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightSpec);
            }
        };
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(8), 0, dp(12));
        scroll.addView(page, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        return page;
    }

    private void previewPane(LinearLayout host, TextView sample) {
        var config = getResources().getConfiguration();
        boolean wide = config.screenWidthDp >= 600 && config.screenHeightDp < 500;
        boolean large = config.fontScale >= 1.6f;
        LinearLayout layout = wide ? row() : column();
        ScrollView preview = settingsViewport();
        preview.setBackground(shape(options.surface(), 20));
        LinearLayout text = column();
        int inset = large ? 4 : 14;
        text.setPadding(dp(inset), dp(inset), dp(inset), dp(inset));
        if (!large && config.screenHeightDp >= 350) {
            TextView caption = label(tr("Станция «Тишина»", "The Quiet Orbit"), 14, options.accent());
            caption.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, new ReaderIcon(this, "bookmark", options.accent()), null);
            text.addView(caption, matchWrap());
        }
        text.addView(sample, matchWrap());
        preview.addView(text);
        if (wide) {
            layout.addView(preview, new LinearLayout.LayoutParams(0, -1, 1));
            space(layout);
            layout.addView(settingsScroll, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            int max = settingsSection == Section.LAYOUT ? 238 : 174;
            int height = Math.min(max, config.screenHeightDp * (settingsSection == Section.LAYOUT ? 30 : 25) / 100);
            layout.addView(preview, new LinearLayout.LayoutParams(-1, dp(height)));
            layout.addView(settingsScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        host.addView(layout, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void restoreScroll(ScrollView scroll, int y) {
        if (y > 0) scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                v.removeOnLayoutChangeListener(this);
                v.scrollTo(0, y);
            }
        });
    }

    private void bookSettingsScope(LinearLayout page) {
        String scopeKey = key(current, "options");
        boolean local = prefs.contains(scopeKey);
        LinearLayout card = settingsCard(page);
        TextView name = label(title(current), 19, options.ink());
        name.setTypeface(Typeface.SERIF);
        name.setCompoundDrawablesRelativeWithIntrinsicBounds(new ReaderIcon(this, "book", options.accent()), null, null, null);
        name.setCompoundDrawablePadding(dp(10));
        card.addView(name, matchWrap());
        Button control = switchRow(card, tr("Только для этой книги", "This book only"), local);
        control.setOnClickListener(view -> {
            if (!local) {
                prefs.edit().putString(scopeKey, options.values.toString()).apply();
                rememberSettingsScroll();
                restoreSettingsPage();
            } else {
                dialogs().setTitle(tr("Вернуть общие настройки?", "Restore shared settings?"))
                        .setMessage(tr("Настройки для этой книги удалятся. Прогресс чтения, закладки и цитаты сохранятся.",
                                "This book’s settings will be removed. Your progress, bookmarks and quotes will stay."))
                        .withExplicitCancel().setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(tr("Вернуть общие настройки", "Restore shared settings"), (dialog, which) -> {
                            if (!settingsOpen || current == null || !scopeKey.equals(key(current, "options"))) return;
                            prefs.edit().remove(scopeKey).apply();
                            options = ReaderOptions.load(prefs, null);
                            speed = options.number("speed", prefs.getInt("speed", 300));
                            rememberSettingsScroll();
                            restoreSettingsPage();
                        }).show();
            }
        });
        card.addView(label(local ? tr("Изменения касаются только этой книги.", "Changes apply only to this book.")
                : tr("Изменения действуют на все книги с общими настройками.", "Changes apply to all books using shared settings."),
                14, options.muted()), matchWrap());
    }
    private int textSize() { return options.number("size", prefs.getInt("typeSize", 21)); }

    private LinearLayout settingsCard(LinearLayout parent) {
        return MjSettingsViews.addCard(parent, options.surface());
    }

    private void settingsDivider(LinearLayout parent) {
        MjSettingsViews.addDivider(parent, options.outline());
    }

    private void addSettingRow(LinearLayout parent, View item) {
        if (parent.getChildCount() > 0) settingsDivider(parent);
        parent.addView(item, matchWrap());
    }

    private boolean roomFor(int width) {
        var config = getResources().getConfiguration();
        int available = config.screenWidthDp - 40;
        if (SettingsMenu.split(this)) {
            int rail = current == null ? ReaderNavigation.railWidth(this) : 0;
            available = (Math.min(ReaderNavigation.MAX_WIDTH, available) - rail - 33) / 2;
        } else if (config.screenHeightDp < 500 && config.screenWidthDp >= 600
                && settingsOpen && !settingsOverview && (settingsSection == Section.LAYOUT || settingsSection == Section.TEXT || settingsSection == Section.PAGING)) {
            available = (Math.min(available, MjDimensions.CONTENT_MAX_WIDTH_DP) - 24) / 2;
        }
        return available >= width * config.fontScale;
    }

    private void quickSettings(LinearLayout page) {
        LinearLayout card = settingsCard(page);
        card.setPadding(dp(8), card.getPaddingTop(), dp(8), card.getPaddingBottom());
        TextView preview = label(tr("За окном станции медленно плыла ночная Земля.",
                "The station turned slowly above the sleeping city."), textSize(), options.ink());
        if (current == null) {
            configureParagraphs(preview, preview.getText().toString());
            preview.setPadding(dp(8), 0, dp(8), 0);
            preview.setMaxLines(2);
            preview.setEllipsize(TextUtils.TruncateAt.END);
            preview.setTag("quick-example");
            card.addView(preview, matchWrap());
            gap(card, 10);
        }
        LinearLayout controls = roomFor(370) ? row() : column();
        controls.setGravity(Gravity.CENTER);
        card.addView(controls, matchWrap());
        LinearLayout size = row();
        TextView value = label(Integer.toString(textSize()), 18, options.ink());
        value.setGravity(Gravity.CENTER);
        value.setMinWidth(dp(32));
        value.setContentDescription(quickSizeDescription());
        for (int delta : new int[]{-1, 1}) {
            Button step = button(delta < 0 ? "A−" : "A+", options.accent(), options.surfaceHigh(), 16, () -> {
                int next = Math.max(10, Math.min(36, textSize() + delta));
                options.put("size", next);
                value.setText(String.format(Locale.getDefault(), "%d", next));
                value.setContentDescription(quickSizeDescription());
                preview.setTextSize(next);
                persistOptions();
            });
            step.setContentDescription(tr(delta < 0 ? "Уменьшить размер текста" : "Увеличить размер текста",
                    delta < 0 ? "Decrease text size" : "Increase text size"));
            step.setTextSize(delta < 0 ? 17 : 20);
            step.setPadding(dp(6), 0, dp(6), 0);
            size.addView(step);
            if (delta < 0) size.addView(value);
        }
        controls.addView(size);
        if (controls.getOrientation() == LinearLayout.HORIZONTAL)
            controls.addView(new View(this), weight());
        else gap(controls, 8);
        controls.addView(themeSwatches(null));
    }

    private String quickSizeDescription() {
        return tr("Размер текста ", "Text size ") + textSize() + " sp";
    }

    private LinearLayout themeSwatches(AlertDialog sheet) {
        LinearLayout strip = row();
        String[] names = SettingsMenu.themes(this);
        for (int i = 0; i < names.length; i++) {
            int index = i;
            ReaderOptions palette = new ReaderOptions("{}");
            palette.put("theme", i);
            boolean selected = i == options.themeIndex();
            Button swatch = button("", false, () -> {});
            swatch.setSelected(selected);
            swatch.setContentDescription(names[i]);
            swatch.setTooltipText(names[i]);
            swatch.setTag("theme-swatch-" + i);
            swatch.setPadding(0, 0, 0, 0);
            GradientDrawable ring = shape(Color.TRANSPARENT, 20);
            if (selected) ring.setStroke(dp(2), options.accent());
            GradientDrawable dot = shape(palette.background(), 16);
            dot.setStroke(dp(1), options.outline());
            LayerDrawable layers = new LayerDrawable(new Drawable[]{feedback(ring), dot,
                    selected ? new ReaderIcon(this, "check", palette.ink()) : new ColorDrawable(Color.TRANSPARENT)});
            for (int j = 0; j < 3; j++) {
                int inset = dp(j == 0 ? 4 : j == 1 ? 8 : 14);
                layers.setLayerInset(j, inset, inset, inset, inset);
            }
            swatch.setBackground(layers);
            swatch.setOnClickListener(v -> {
                if (options.themeIndex() == index) return;
                PointF origin = ThemeTransition.centerOnScreen(v);
                if (sheet != null) sheet.dismiss();
                changeTheme(index, origin);
                if (sheet != null) root.post(() -> {
                    if (current != null && !settingsOpen && !isFinishing() && !isDestroyed()) quickAppearance();
                });
            });
            if (i > 0) space(strip);
            strip.addView(swatch, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        return strip;
    }

    private enum Choice { FONT, THEME, ACCENT, SEGMENT, PIVOT, SORT }

    private void choices(LinearLayout parent, Choice kind, String[] names, int selected, IntConsumer change) {
        boolean tiles = kind == Choice.FONT || kind == Choice.THEME;
        boolean dots = kind == Choice.ACCENT || kind == Choice.PIVOT;
        int columns = switch (kind) {
            case THEME, FONT -> roomFor(310) ? 2 : 1;
            case ACCENT -> roomFor(360) ? 4 : roomFor(200) ? 2 : 1;
            case SORT -> 1;
            default -> roomFor(names.length == 3 ? 344 : 270) ? names.length : 1;
        };
        LinearLayout[] cells = new LinearLayout[names.length];
        ImageView[] marks = new ImageView[names.length];
        int[] colors = new int[names.length];
        IntConsumer select = value -> {
            for (int i = 0; i < cells.length; i++) {
                boolean active = value == i;
                cells[i].setSelected(active);
                marks[i].setVisibility(active ? View.VISIBLE : View.INVISIBLE);
                GradientDrawable bg = shape(active && !tiles ? options.selection() : colors[i], 16);
                if (active || tiles) bg.setStroke(dp(active ? 2 : 1), active ? options.accent() : options.subtleOutline());
                cells[i].setBackground(options.tonalFeedback(bg, getResources().getDisplayMetrics().density));
            }
        };
        LinearLayout line = null;
        for (int i = 0; i < names.length; i++) {
            if (i % columns == 0) {
                if (i > 0) gap(parent, 8);
                line = row();
                parent.addView(line, matchWrap());
            } else space(line);
            int index = i;
            ReaderOptions palette = options;
            if (kind == Choice.THEME || kind == Choice.FONT) {
                palette = new ReaderOptions("{}");
                palette.put(kind == Choice.THEME ? "theme" : "font", i);
            }
            colors[i] = kind == Choice.THEME ? palette.background() : options.surface();
            int ink = kind == Choice.THEME ? palette.ink() : options.ink();
            LinearLayout cell = cells[i] = row();
            cell.setMinimumHeight(dp(tiles ? 82 : dots ? 84 : kind == Choice.SORT ? 60 : 52));
            cell.setPadding(dp(tiles ? 14 : 6), dp(8), dp(tiles ? 12 : 6), dp(8));
            cell.setFocusable(true);
            cell.setContentDescription(names[i]);
            cell.setTag("choice-" + kind + "-" + i);
            cell.setOnClickListener(v -> {
                if (v.isSelected()) return;
                select.accept(index);
                if (kind == Choice.THEME) changeTheme(index, ThemeTransition.centerOnScreen(v));
                else change.accept(index);
            });
            LinearLayout words = column();
            words.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            if (!tiles && kind != Choice.SORT) words.setGravity(Gravity.CENTER);
            if (tiles) {
                TextView example = label("Aa", 28, ink);
                example.setTypeface(palette.typeface(this));
                words.addView(example);
            }
            if (dots) {
                int color = kind == Choice.ACCENT ? options.accent(i) : pivotColor(i);
                View dot = new View(this);
                dot.setBackground(shape(color, 16));
                words.addView(dot, new LinearLayout.LayoutParams(dp(30), dp(30)));
                gap(words, 6);
            }
            TextView caption = label(names[i], dots ? 13 : tiles ? 14 : 15, ink);
            caption.setGravity(tiles || kind == Choice.SORT ? Gravity.START : Gravity.CENTER);
            words.addView(caption, matchWrap());
            cell.addView(words, weight());
            ImageView mark = marks[i] = new ImageView(this);
            mark.setImageDrawable(new ReaderIcon(this, "check", kind == Choice.THEME ? ink : options.accent()));
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (dots) {
                var corner = new LinearLayout.LayoutParams(dp(16), dp(16));
                corner.setMarginStart(-dp(16));
                corner.gravity = Gravity.TOP;
                cell.addView(mark, corner);
            } else cell.addView(mark, new LinearLayout.LayoutParams(dp(20), dp(20)));
            line.addView(cell, weight());
        }
        select.accept(Math.max(0, Math.min(names.length - 1, selected)));
    }

    private void fontSettings(LinearLayout page, TextView sample) {
        String excerpt = tr("В четыре утра станция проходила над ночной стороной Земли.",
                "At four in the morning the station passed over the night side of Earth.");
        sample.setText(excerpt);
        sample.setTag("text-size-preview");
        sample.setPadding(0, dp(8), 0, 0);
        configureParagraphs(sample, excerpt);
        settingsMenu.heading(page, tr("Шрифт", "Typeface"));
        choices(page, Choice.FONT, settingsMenu.fonts(), options.fontIndex(), value -> {
            options.put("font", value);
            sample.setTypeface(options.typeface(this));
            persistOptions();
        });
        LinearLayout sizes = settingsMenu.group(page, tr("Размер и интервалы", "Size & spacing"));
        settingRange(sizes, tr("Размер текста", "Text size"), " sp", 10, 36, textSize(),
                value -> saveNumber("size", value), value -> sample.setTextSize(value));
        settingRange(sizes, tr("Межстрочный интервал", "Line height"), "%", 110, 200, options.number("line", 150),
                value -> saveNumber("line", value), value -> sample.setLineSpacing(0, value / 100f));
        toggle(sizes, tr("Переносы слов", "Word hyphenation"), options.flag("hyphenation", true), checked -> {
            saveFlag("hyphenation", checked);
            configureParagraphs(sample, excerpt);
        });
    }

    private void saveNumber(String key, int value) {
        options.put(key, value);
        persistOptions();
    }

    private void saveFlag(String key, boolean enabled) {
        options.put(key, enabled);
        persistOptions();
    }
    @android.annotation.SuppressLint("NewApi") // LineBreaker constants are inlined on Android 8.
    private void configureParagraphs(TextView text, String excerpt) {
        text.setTypeface(options.typeface(this));
        text.setLineSpacing(0, options.number("line", 150) / 100f);
        text.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY);
        text.setHyphenationFrequency(options.flag("hyphenation", true) ? Layout.HYPHENATION_FREQUENCY_FULL : Layout.HYPHENATION_FREQUENCY_NONE);
        text.setTextLocale(ReaderText.language(excerpt));
        text.setIncludeFontPadding(false);
        alignParagraphs(text, options.number("alignment", 0));
    }
    @android.annotation.SuppressLint("NewApi")
    private void alignParagraphs(TextView text, int alignment) {
        text.setGravity(alignment == 2 ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        text.setJustificationMode(alignment == 1 ? android.graphics.text.LineBreaker.JUSTIFICATION_MODE_INTER_WORD
                : android.graphics.text.LineBreaker.JUSTIFICATION_MODE_NONE);
    }
    private void paragraphSettings(LinearLayout page, TextView sample) {
        // Keep the paragraph break in view even when the system enlarges the type.
        String excerpt = sample.getTextSize() > dp(26)
                ? tr("Стемнело.\n\nВзошла луна.", "Night fell.\n\nThe moon rose.")
                : tr("За окном станции медленно плыла ночная Земля.\n\nЛида следила за одним из огней внизу.",
                        "The station turned slowly above the sleeping city.\n\nMaya watched the lights below.");
        Books.Book example = new Books.Book("", "", "", excerpt);
        ReaderOptions draft = new ReaderOptions(options.values.toString());
        sample.setTag("paragraph-preview");
        configureParagraphs(sample, excerpt);
        Runnable refresh = () -> {
            int margin = dp(draft.number("margin", 8));
            sample.setPadding(margin, dp(12), margin, dp(12));
            sample.setText(ReaderText.style(this, example, draft, 0, excerpt.length()));
        };
        refresh.run();
        LinearLayout content = settingsMenu.group(page, tr("Отступы", "Spacing"));
        paragraphRange(content, tr("Боковые поля", "Margins"), "margin", 40, 8, draft, refresh);
        paragraphRange(content, tr("Красная строка", "Paragraph indent"), "indent", 48, 20, draft, refresh);
        paragraphRange(content, tr("Между абзацами", "Paragraph spacing"), "paragraphGap", 32, 8, draft, refresh);
        settingsMenu.heading(page, tr("Выравнивание", "Alignment"));
        choices(page, Choice.SEGMENT, settingsMenu.alignment(), options.number("alignment", 0), value -> {
            alignParagraphs(sample, value);
            saveNumber("alignment", value);
        });
    }
    private void paragraphRange(LinearLayout parent, String title, String key, int max, int defaultValue,
                                ReaderOptions draft, Runnable refresh) {
        settingRange(parent, title, " dp", 0, max, options.number(key, defaultValue),
                value -> { options.put(key, value); persistOptions(); },
                value -> { draft.put(key, value); refresh.run(); });
    }
    private void displaySettings(LinearLayout page) {
        settingsMenu.heading(page, tr("Тема страницы", "Page theme"));
        choices(page, Choice.THEME, SettingsMenu.themes(this), options.themeIndex(), null);
        settingsMenu.heading(page, tr("Цвет акцента", "Accent color"));
        choices(page, Choice.ACCENT, settingsMenu.accents(), options.accentIndex(), value -> {
            options.put("accent", value);
            changedOptions();
        });
        LinearLayout screen = settingsMenu.group(page, tr("Экран", "Display"));
        int brightness = options.number("brightness", 0);
        int[] manual = {brightness == 0 ? options.number("lastBrightness", 55) : brightness};
        LinearLayout controls = column();
        toggle(screen, tr("Системная яркость", "System brightness"),
                tr("Как на устройстве", "Use the device setting"), brightness == 0, checked -> {
            controls.setVisibility(checked ? View.GONE : View.VISIBLE);
            saveNumber("brightness", checked ? 0 : manual[0]);
            applyWindow();
        });
        screen.addView(controls, matchWrap());
        controls.setVisibility(brightness == 0 ? View.GONE : View.VISIBLE);
        settingRange(controls, tr("Яркость", "Brightness"), "%", 1, 100, manual[0], value -> {
            manual[0] = value;
            options.put("lastBrightness", value);
            saveNumber("brightness", value);
            applyWindow();
        }, value -> {});
        toggle(screen, tr("Не выключать экран", "Keep screen awake"),
                tr("Пока открыта книга", "While a book is open"), options.flag("awake", false),
                value -> { saveFlag("awake", value); applyWindow(); });
        toggle(screen, tr("Заблокировать поворот", "Lock screen rotation"), options.flag("lockRotation", false),
                value -> { saveFlag("lockRotation", value); applyWindow(); });
    }

    private void pagingSettings(LinearLayout page) {
        var config = getResources().getConfiguration();
        boolean compact = config.screenHeightDp < 500 && config.screenWidthDp >= 600;
        LinearLayout host = compact ? row() : page;
        LinearLayout example = column();
        LinearLayout settings = compact ? column() : page;
        if (compact) {
            host.setGravity(Gravity.TOP);
            host.addView(example, weight());
            host.addView(new View(this), new LinearLayout.LayoutParams(dp(24), 1));
            host.addView(settings, weight());
            page.addView(host, matchWrap());
        } else settingsMenu.heading(settings, tr("Как читать", "How to read"));

        LinearLayout controls = column();
        Runnable refresh = () -> {
            boolean pages = options.flag("pages", false);
            ReadingModePreview sample = new ReadingModePreview(this, options, compact);
            example.removeAllViews();
            LinearLayout card = settingsCard(example);
            card.setPadding(dp(16), dp(16), dp(16), dp(16));
            card.addView(sample, new LinearLayout.LayoutParams(-1, dp(compact ? 152 : 202)));
            gap(card, 14);
            if (!compact) {
                TextView hint = label(pages ? tr("Листайте влево и вправо", "Swipe left or right")
                        : tr("Проведите вверх", "Swipe up"), 18, options.ink());
                hint.setTypeface(Typeface.DEFAULT_BOLD);
                card.addView(hint);
                gap(card, 14);
            }
            TextView help = label("", 14, options.muted());
            help.setLineSpacing(0, 1.14f);
            if (compact) help.setGravity(Gravity.CENTER);
            card.addView(help, matchWrap());
            controls.removeAllViews();
            toggle(controls, tr("Кнопки громкости", "Volume keys"), compact ? null :
                    tr("Переход по тексту при чтении", "Move through the text while reading"), options.flag("volumePages", false),
                    value -> saveFlag("volumePages", value));
            if (pages) {
                boolean edges = options.flag("edgeTurns", true);
                pageTurnHint(help, edges, compact);
                toggle(controls, tr("Листать касанием края", "Tap page edges to turn"), compact ? null :
                        tr("Слева назад, справа вперёд", "Left to go back, right to advance"), edges, value -> {
                    saveFlag("edgeTurns", value);
                    sample.setEdgeTurns(value);
                    pageTurnHint(help, value, compact);
                });
            } else help.setText(compact ? tr("Для прокрутки проведите вверх.", "Swipe up to scroll.") :
                    tr("Текст движется непрерывно. Коснитесь страницы, чтобы показать или скрыть панели.",
                            "Text scrolls continuously. Tap the page to show or hide the controls."));
        };
        readingModeSwitch(settings, refresh);
        if (compact) {
            gap(settings, 12);
            LinearLayout card = settingsCard(settings);
            ((LinearLayout.LayoutParams) card.getLayoutParams()).topMargin = 0;
            card.setPadding(dp(12), 0, dp(12), 0);
            card.addView(controls, matchWrap());
        } else {
            gap(page, 18);
            page.addView(example, matchWrap());
            settingsMenu.group(page, tr("Управление", "Controls")).addView(controls, matchWrap());
        }
        refresh.run();
    }

    private void pageTurnHint(TextView help, boolean edges, boolean compact) {
        if (compact) help.setText(edges ? tr("Для перелистывания коснитесь края страницы.", "Tap a page edge to turn.")
                : tr("Проведите влево или вправо.", "Swipe left or right."));
        else help.setText(edges ? tr("Попробуйте коснуться края в примере. Касание центра покажет или скроет подсказки.",
                "Try tapping either edge in the preview. Tap the center to show or hide the controls.")
                : tr("Попробуйте перелистнуть пример свайпом. Касания краёв отключены.",
                "Swipe across the preview to turn the page. Edge taps are off."));
    }

    private void readingModeSwitch(LinearLayout parent, Runnable refresh) {
        LinearLayout bar = roomFor(270) ? row() : column();
        bar.setPadding(dp(2), dp(2), dp(2), dp(2));
        bar.setBackground(shape(options.surface(), 17));
        String[] modes = settingsMenu.modes();
        boolean horizontal = bar.getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout[] items = new LinearLayout[2];
        ImageView[] checks = new ImageView[2];
        IntConsumer select = selected -> {
            for (int i = 0; i < items.length; i++) {
                boolean active = selected == i;
                items[i].setSelected(active);
                items[i].setBackground(options.tonalFeedback(shape(active ? options.settingsSelection()
                        : Color.TRANSPARENT, 15), getResources().getDisplayMetrics().density));
                checks[i].setVisibility(active ? View.VISIBLE : View.GONE);
            }
        };
        for (int i = 0; i < modes.length; i++) {
            int index = i;
            if (i > 0) { if (horizontal) space(bar); else gap(bar, 8); }
            LinearLayout item = items[i] = row();
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(48));
            item.setPadding(dp(6), dp(6), dp(6), dp(6));
            item.setContentDescription(modes[i]);
            item.setFocusable(true);
            item.setTag("choice-SEGMENT-" + i);
            ImageView check = checks[i] = new ImageView(this);
            check.setImageDrawable(new ReaderIcon(this, "check", options.accent()));
            var params = new LinearLayout.LayoutParams(dp(18), dp(18));
            params.setMarginEnd(dp(5));
            item.addView(check, params);
            TextView title = label(modes[i], 15, options.ink());
            title.setGravity(Gravity.CENTER);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(title);
            item.setOnClickListener(v -> {
                if (v.isSelected()) return;
                select.accept(index);
                saveFlag("pages", index == 1);
                refresh.run();
            });
            bar.addView(item, horizontal ? weight() : matchWrap());
        }
        select.accept(options.flag("pages", false) ? 1 : 0);
        parent.addView(bar, matchWrap());
    }

    private void rsvpSettings(LinearLayout page) {
        LinearLayout example = settingsCard(page);
        FocusView preview = new FocusView();
        example.addView(preview, new LinearLayout.LayoutParams(-1, dp(126)));
        String[] words = tr("Лида взяла ту, где была ночь.", "Maya chose the one where it was night.").split(" ");
        LinearLayout actions = roomFor(334) ? row() : column();
        String playLabel = tr("Проба темпа", "Try speed");
        Button start = button(playLabel, true, () -> {});
        Button next = button(tr("Другое слово", "Next word"), options.accent(), options.selection(), 16, () -> {});
        class Trial implements Runnable {
            int index;
            boolean running;
            void show(String word) {
                preview.sampleWord = word;
                preview.setContentDescription(tr("Пример: ", "Preview: ") + word);
                preview.invalidate();
            }
            void stop() {
                handler.removeCallbacks(this);
                running = false;
                start.setText(playLabel);
                next.setEnabled(true);
            }
            @Override public void run() {
                if (!preview.isAttachedToWindow() || index >= words.length) {
                    stop();
                    return;
                }
                String word = words[index++];
                show(word);
                handler.postDelayed(this, wordDelay(word));
            }
        }
        Trial trial = new Trial();
        trial.show(tr("станция", "station"));
        stopSettingsTrial = trial::stop;
        start.setOnClickListener(v -> {
            if (trial.running) trial.stop();
            else {
                trial.index = 0;
                trial.running = true;
                start.setText(tr("Остановить", "Stop"));
                next.setEnabled(false);
                trial.run();
            }
        });
        next.setOnClickListener(v -> trial.show(words[trial.index++ % words.length]));
        boolean stack = actions.getOrientation() == LinearLayout.VERTICAL;
        actions.addView(next, stack ? matchWrap() : weight());
        if (stack) gap(actions, 8); else space(actions);
        actions.addView(start, stack ? matchWrap() : weight());
        example.addView(actions, matchWrap());
        LinearLayout tempo = settingsMenu.group(page, tr("Темп чтения", "Reading pace"));
        settingRange(tempo, tr("Скорость", "Speed"), tr(" слов/мин", " words/min"), 100, 900, speed,
                value -> { speed = value; saveNumber("speed", value); }, value -> {});
        addSettingRow(tempo, settingsMenu.link(Section.PAUSES, "clock", false));
        LinearLayout word = settingsMenu.group(page, tr("Вид слова", "Word display"));
        settingRange(word, tr("Размер слова", "Word size"), " sp", 24, 64, options.number("rsvpSize", DEFAULT_WORD_SIZE),
                value -> saveNumber("rsvpSize", value), value -> { preview.previewSize = value; preview.invalidate(); });
        settingsDivider(word);
        gap(word, 12);
        word.addView(label(tr("Цвет опорной буквы", "Anchor letter color"), 16, options.ink()));
        gap(word, 8);
        choices(word, Choice.PIVOT, new String[]{tr("Акцент", "Accent"), tr("Коралл", "Coral"), tr("Голубой", "Blue")},
                options.number("pivotColor", 0), value -> { saveNumber("pivotColor", value); preview.invalidate(); });
        gap(word, 8);
        toggle(word, tr("Направляющие", "Guides"),
                tr("Показывают точку фиксации взгляда", "Mark where to focus your eyes"), options.flag("guides", true),
                value -> { saveFlag("guides", value); preview.invalidate(); });
    }

    private int pivotColor(int color) {
        return color == 1 ? (options.light() ? 0xFFAC2B39 : 0xFFFF96A0)
                : color == 2 ? (options.light() ? 0xFF07577A : 0xFF8BD9FF) : options.accent();
    }

    private void pauseSettings(LinearLayout page) {
        LinearLayout startup = settingsMenu.group(page, tr("Перед чтением", "Before reading"));
        toggle(startup, tr("Обратный отсчёт", "Start countdown"),
                tr("Даёт время сосредоточиться", "Give yourself time to focus"), options.flag("countdown", true),
                value -> saveFlag("countdown", value));
        pauseControl(page, tr("Знаки препинания", "Punctuation"), tr("Паузы на знаках", "Punctuation pauses"),
                tr("После запятых, точек и других знаков", "Pause after commas, periods and other punctuation"),
                "punctuation", "pauseStrength", tr("Длительность пауз", "Pause length"), 0, 200, 100);
        pauseControl(page, tr("Длинные слова", "Long words"), tr("Показывать дольше", "Show for longer"),
                tr("Больше времени на слова длиннее 9 букв", "Give words over 9 letters more time"),
                "longWords", "longPause", tr("Время на слово", "Word duration"), 100, 250, 135);
        gap(page, 16);
        page.addView(label(tr("100% — обычная длительность. При 150% пауза или показ слова длится в полтора раза дольше.",
                "100% is the usual duration. At 150% the pause or word lasts one and a half times as long."), 14, options.muted()));
    }

    private void pauseControl(LinearLayout page, String title, String caption, String hint, String flag, String key,
                              String name, int min, int max, int initial) {
        LinearLayout card = settingsMenu.group(page, title);
        LinearLayout controls = column();
        toggle(card, caption, hint, options.flag(flag, true), enabled -> {
            saveFlag(flag, enabled);
            controls.setVisibility(enabled ? View.VISIBLE : View.GONE);
        });
        controls.setVisibility(options.flag(flag, true) ? View.VISIBLE : View.GONE);
        card.addView(controls, matchWrap());
        settingRange(controls, name, "%", min, max, options.number(key, initial), value -> saveNumber(key, value), value -> {});
    }

    private void librarySettings(LinearLayout page) {
        settingsMenu.heading(page, tr("Вид библиотеки", "Library layout"));
        LinearLayout preview = column();
        Runnable refresh = () -> {
            preview.removeAllViews();
            LinearLayout card = settingsCard(preview);
            boolean tiles = gridEnabled();
            LinearLayout examples = tiles ? row() : column();
            for (int i = 0; i < 2; i++) {
                int index = sort == 0 ? i : 1 - i;
                if (i > 0) {
                    if (tiles) space(examples); else gap(examples, 16);
                }
                LinearLayout item = tiles ? column() : row();
                item.setGravity(tiles ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL);
                String title = index == 0 ? "Станция «Тишина»" : "The Quiet Orbit";
                ImageView cover = new ImageView(this);
                cover.setImageDrawable(new CoverArt(title, index == 0 ? 1 : 0));
                int width = tiles ? (roomFor(340) ? 136 : 88) : 72;
                item.addView(cover, new LinearLayout.LayoutParams(dp(width), dp(width * 3 / 2)));
                if (tiles) gap(item, 8); else space(item);
                LinearLayout details = column();
                TextView caption = label(title, tiles ? 15 : 17, options.ink());
                caption.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                if (tiles) caption.setGravity(Gravity.CENTER);
                details.addView(caption, matchWrap());
                if (!tiles) {
                    details.addView(label(getString(R.string.demo_author), 14, options.muted()));
                    gap(details, 8);
                    int percent = index == 0 ? 64 : 21;
                    LinearLayout progress = row();
                    progress.addView(libraryProgress(percent), new LinearLayout.LayoutParams(0, dp(4), 1));
                    space(progress);
                    progress.addView(label(percent + "%", 13, options.accent()));
                    details.addView(progress);
                }
                item.addView(details, tiles ? matchWrap() : weight());
                examples.addView(item, tiles ? weight() : matchWrap());
            }
            card.addView(examples, matchWrap());
        };
        choices(page, Choice.SEGMENT, new String[]{tr("Список", "List"), tr("Сетка", "Grid")}, gridEnabled() ? 1 : 0,
                value -> { grid = value == 1; prefs.edit().putBoolean("grid", grid).apply(); refresh.run(); settingsMenu.refresh(Section.LIBRARY); });
        gap(page, 16);
        page.addView(preview, matchWrap());
        refresh.run();
        settingsMenu.heading(page, tr("Сортировка", "Sort order"));
        choices(page, Choice.SORT, settingsMenu.sorts(), sort,
                value -> { setSort(value); refresh.run(); settingsMenu.refresh(Section.LIBRARY); });
    }

    private class FocusView extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        String sampleWord;
        int previewSize = -1;
        final Typeface typeface = options.fontIndex() == 3 ? options.typeface(MainActivity.this) : Typeface.SANS_SERIF;
        FocusView() { super(MainActivity.this); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES); }
        @Override protected void onDraw(Canvas canvas) {
            float center = getWidth() / 2f, middleY = getHeight() / 2f;
            String word = sampleWord != null ? sampleWord : countdown > 0 ? String.valueOf(countdown) : reading.words.get(position);
            int pivot = ReadingText.pivot(word), end = word.offsetByCodePoints(pivot, 1);
            String left = word.substring(0, pivot), middle = word.substring(pivot, end), right = word.substring(end);
            paint.setTypeface(typeface);
            int size = previewSize >= 0 ? previewSize : options.number("rsvpSize", DEFAULT_WORD_SIZE);
            float textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                    size, getResources().getDisplayMetrics());
            paint.setTextSize(textSize);
            float extent = Math.max(paint.measureText(left), paint.measureText(right)) + paint.measureText(middle) / 2;
            float horizontal = (center - dp(4)) / Math.max(1, extent);
            float vertical = (getHeight() - dp(24)) / Math.max(1, paint.descent() - paint.ascent());
            paint.setTextSize(textSize * Math.max(0, Math.min(1, Math.min(horizontal, vertical))));
            float baseline = middleY - (paint.ascent() + paint.descent()) / 2;
            float leftEdge = center - paint.measureText(middle) / 2 - paint.measureText(left);
            float rightStart = center + paint.measureText(middle) / 2;
            float rightEdge = rightStart + paint.measureText(right);
            if (options.flag("guides", true)) {
                paint.setColor(options.subtleOutline());
                paint.setStrokeWidth(dp(1));
                int wordGap = dp(10);
                if (leftEdge > wordGap) canvas.drawLine(0, middleY, leftEdge - wordGap, middleY, paint);
                if (rightEdge + wordGap < getWidth()) canvas.drawLine(rightEdge + wordGap, middleY, getWidth(), middleY, paint);
                float markerStart = Math.min(middleY - dp(6), Math.max(dp(30), Math.abs(paint.ascent()) / 2 + dp(12)));
                float markerEnd = Math.min(middleY - dp(2), markerStart + dp(20));
                paint.setColor(options.accent());
                paint.setAlpha(155);
                canvas.drawLine(center, middleY - markerEnd, center, middleY - markerStart, paint);
                canvas.drawLine(center, middleY + markerStart, center, middleY + markerEnd, paint);
            }
            paint.setColor(options.ink());
            canvas.drawText(left, leftEdge, baseline, paint);
            canvas.drawText(right, rightStart, baseline, paint);
            int color = options.number("pivotColor", 0);
            paint.setColor(pivotColor(color));
            canvas.drawText(middle, center - paint.measureText(middle) / 2, baseline, paint);
        }
    }
    static final class CoverArt extends Drawable {
        final String title;
        final int seed;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final TextPaint lettering = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        StaticLayout titleLayout;
        CoverArt(String title, int seed) { this.title = title; this.seed = seed; }
        @Override protected void onBoundsChange(Rect bounds) {
            if (title.isEmpty()) return;
            lettering.setColor(0xFFF0EDDB); lettering.setTypeface(Typeface.create("serif", Typeface.BOLD));
            lettering.setTextSize(bounds.width() * .115f);
            titleLayout = StaticLayout.Builder.obtain(title, 0, title.length(), lettering, Math.max(1, (int) (bounds.width() * .76f)))
                    .setIncludePad(false).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build();
        }
        @Override public void draw(Canvas canvas) {
            Rect b = getBounds(); float width = b.width(), height = b.height();
            int[] colors = {0xFF173F3C, 0xFF3B304D, 0xFF243C56, 0xFF563B2D};
            int[] accents = {0xFFB8D5B6, 0xFFD5B8CB, 0xFFB6CED5, 0xFFE0BE8D};
            int variant = Math.floorMod(seed, colors.length);
            canvas.save(); canvas.clipRect(b);
            paint.setStyle(Paint.Style.FILL); paint.setColor(colors[variant]); canvas.drawRect(b, paint);
            paint.setColor(0x30000000); canvas.drawRect(b.left, b.top, b.left + width * .045f, b.bottom, paint);
            paint.setColor(accents[variant]); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1, width * .006f));
            for (int i = 0; i < 4; i++) {
                float radius = width * (.10f + .06f * i);
                canvas.drawCircle(b.left + width * (.5f + (variant % 2 == 0 ? .12f : -.12f)), b.top + height * .33f, radius, paint);
            }
            canvas.drawLine(b.left + width * .12f, b.top + height * .55f, b.right - width * .12f, b.top + height * .55f, paint);
            paint.setStyle(Paint.Style.FILL); paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            paint.setTextSize(width * .045f);
            canvas.drawText("M J  /  R E A D E R", b.left + width * .12f, b.top + height * .10f, paint);
            if (titleLayout != null) {
                canvas.translate(b.left + width * .12f, b.top + height * .62f);
                titleLayout.draw(canvas);
            }
            canvas.restore();
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); lettering.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); lettering.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
    private class ControlIcon extends Drawable {
        private final String symbol;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ControlIcon(String symbol, int color) {
            this.symbol = symbol;
            paint.setColor(color);
            paint.setStrokeWidth(dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStyle(Paint.Style.STROKE);
        }
        @Override public int getIntrinsicWidth() { return dp(24); }
        @Override public int getIntrinsicHeight() { return dp(24); }
        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 24f, b.height() / 24f);
            paint.setStrokeWidth(2);
            if (symbol.equals("+") || symbol.equals("−")) {
                canvas.drawLine(5, 12, 19, 12, paint);
                if (symbol.equals("+")) canvas.drawLine(12, 5, 12, 19, paint);
            } else if (symbol.equals("⌄") || symbol.equals("⌃")) {
                if (symbol.equals("⌃")) { canvas.translate(0, 24); canvas.scale(1, -1); }
                canvas.drawLine(6, 9, 12, 15, paint);
                canvas.drawLine(12, 15, 18, 9, paint);
            } else {
                if (symbol.equals("→")) { canvas.translate(24, 0); canvas.scale(-1, 1); }
                canvas.drawLine(14, 5, 7, 12, paint);
                canvas.drawLine(7, 12, 14, 19, paint);
                if (!symbol.equals("‹")) canvas.drawLine(7, 12, 21, 12, paint);
            }
            canvas.restore();
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + .5f); }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout;
    }
    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this); layout.setGravity(Gravity.CENTER_VERTICAL); return layout;
    }
    private LinearLayout.LayoutParams matchWrap() { return new LinearLayout.LayoutParams(-1, -2); }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }
    private void space(LinearLayout parent) { parent.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1)); }
    private void gap(LinearLayout parent, int size) { parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(size))); }
    private TextView label(String value, int size, int color) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color); return view;
    }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable(); background.setColor(color); background.setCornerRadius(dp(radius)); return background;
    }
    private Drawable feedback(GradientDrawable background) {
        return options.feedback(background, getResources().getDisplayMetrics().density);
    }
    private Button button(String title, boolean accent, Runnable action) {
        Button control = button(title, accent ? options.onAccent() : options.ink(),
                accent ? options.accent() : options.surface(), 16, action);
        if (accent) control.setMinHeight(dp(52));
        return control;
    }
    private Button button(String title, int foreground, int background, int radius, Runnable action) {
        Button button = new Button(this);
        button.setText(title); button.setTextSize(16); button.setAllCaps(false);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(ReaderIcon.forLabel(this, title, foreground), null, null, null);
        button.setCompoundDrawablePadding(dp(8));
        if (Arrays.asList("+", "−", "←", "→", "‹").contains(title)) {
            button.setText("");
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(new ControlIcon(title, foreground), null, null, null);
        }
        button.setTextColor(foreground);
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setMinHeight(dp(48)); button.setMinWidth(dp(48)); button.setMinimumWidth(dp(48));
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        button.setBackground(feedback(shape(background, radius)));
        button.setOnClickListener(v -> action.run());
        return button;
    }
    private ProgressBar libraryProgress(int percent) {
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        GradientDrawable fill = shape(options.accent(), 2);
        if (options.vividSelection()) {
            fill.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            fill.setColors(new int[]{options.brand(), 0xFFFF84DC});
        }
        LayerDrawable track = new LayerDrawable(new Drawable[]{shape(options.surfaceHigh(), 2),
                new ScaleDrawable(fill, Gravity.START, 1f, -1f)});
        track.setId(0, android.R.id.background);
        track.setId(1, android.R.id.progress);
        progress.setProgressDrawable(track);
        progress.setProgress(percent);
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return progress;
    }
    private EditText field(String value) {
        EditText input = new EditText(this);
        input.setText(value); input.setTextColor(options.ink()); input.setHintTextColor(options.muted());
        input.setTextSize(16); input.setMinHeight(dp(48)); input.setMinimumHeight(dp(48));
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable fieldBackground = shape(options.surface(), 16);
        fieldBackground.setStroke(dp(1), options.outline());
        input.setBackground(feedback(fieldBackground));
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setBackgroundTintList(null);
        return input;
    }
    private EditText labeledField(LinearLayout parent, String label, String value) {
        TextView caption = label(label, 14, options.muted());
        EditText input = field(value);
        input.setId(View.generateViewId()); caption.setLabelFor(input.getId());
        parent.addView(caption); parent.addView(input, matchWrap()); gap(parent, 8); return input;
    }
    private TextWatcher watcher(Runnable change) {
        return new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { change.run(); }
            public void afterTextChanged(Editable editable) {}
        };
    }
    private SeekBar.OnSeekBarChangeListener seekListener(IntConsumer change) {
        return new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int value, boolean user) { if (user) change.accept(value); }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        };
    }
    private void playbackLabel(int resource) {
        play.setText(resource);
        play.setCompoundDrawablesRelativeWithIntrinsicBounds(
                new ReaderIcon(this, resource == R.string.pause ? "pause" : "play", options.onAccent()), null, null, null);
        centerFocusIcon(play);
    }
    private void centerFocusIcon(Button button) {
        Drawable icon = button.getCompoundDrawablesRelative()[0];
        if (icon == null || button.getWidth() == 0) return;
        int textWidth = (int) Math.ceil(button.getPaint().measureText(button.getText().toString()));
        int group = icon.getBounds().width() + button.getCompoundDrawablePadding() + textWidth;
        int padding = Math.max(dp(8), (button.getWidth() - group) / 2);
        button.setPaddingRelative(padding, button.getPaddingTop(), padding, button.getPaddingBottom());
    }
    private void tintSeekBar(SeekBar bar) {
        bar.setProgressTintList(null);
        bar.setProgressBackgroundTintList(null);
        bar.setThumbTintList(null);
        bar.setSplitTrack(false);
        bar.setBackground(feedback(shape(options.background(), 12)));
        bar.setPadding(dp(12), 0, dp(12), 0);
        bar.setProgressDrawable(new Drawable() {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float y = b.exactCenterY(), radius = dp(3);
                paint.setColor(options.muted()); paint.setAlpha(100);
                canvas.drawRoundRect(b.left, y - radius, b.right, y + radius, radius, radius, paint);
                paint.setColor(options.accent()); paint.setAlpha(255);
                canvas.drawRoundRect(b.left, y - radius, b.left + b.width() * getLevel() / 10000f,
                        y + radius, radius, radius, paint);
            }
            @Override protected boolean onLevelChange(int level) { invalidateSelf(); return true; }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        });
        GradientDrawable thumb = shape(options.accent(), 10);
        thumb.setSize(dp(20), dp(20));
        thumb.setStroke(dp(3), options.surface());
        bar.setThumb(thumb);
        bar.setThumbOffset(dp(10));
    }
    private void settingRange(LinearLayout parent, String title, String unit, int min, int max, int value,
                              IntConsumer change, IntConsumer preview) {
        LinearLayout row = roomFor(280) ? row() : column();
        row.setPadding(dp(4), dp(8), dp(4), dp(8));
        boolean stack = row.getOrientation() == LinearLayout.VERTICAL;
        LinearLayout labels = column();
        TextView caption = label(title, 16, options.ink());
        caption.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labels.addView(caption);
        TextView number = label(value + unit, 15, options.accent());
        labels.addView(number);
        SeekBar bar = new SeekBar(this);
        tintSeekBar(bar);
        bar.setBackground(feedback(shape(Color.TRANSPARENT, 8)));
        bar.setPadding(dp(6), 0, dp(6), 0);
        GradientDrawable thumb = shape(options.accent(), 6);
        thumb.setSize(dp(12), dp(12));
        bar.setThumb(thumb);
        bar.setThumbOffset(dp(6));
        bar.setContentDescription(title);
        bar.setMax(max - min);
        bar.setProgress(value - min);
        LinearLayout keys = row();
        for (int direction : new int[]{-1, 1}) {
            Button b = button(direction < 0 ? "−" : "+", options.accent(), options.surfaceHigh(), 16, () -> {
                int step = max == 900 ? 25 : max >= 100 ? 5 : 1;
                bar.setProgress(bar.getProgress() + direction * step);
                change.accept(min + bar.getProgress());
            });
            b.setContentDescription((direction < 0 ? tr("Уменьшить ", "Decrease ") : tr("Увеличить ", "Increase ")) + title);
            if (direction > 0) space(keys);
            keys.addView(b, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        if (stack) {
            row.addView(labels, matchWrap());
            var track = new LinearLayout.LayoutParams(0, dp(48), 1);
            track.setMarginEnd(dp(8));
            keys.addView(bar, 0, track);
            row.addView(keys, matchWrap());
        } else {
            // Anchor the track below a wrapping label, with a full 48 dp drag target.
            FrameLayout adjust = new FrameLayout(this);
            labels.setPadding(0, 0, 0, dp(20));
            adjust.addView(labels, new FrameLayout.LayoutParams(-1, -2));
            bar.setPadding(dp(6), dp(28), dp(6), 0);
            adjust.addView(bar, new FrameLayout.LayoutParams(-1, dp(48), Gravity.BOTTOM));
            row.addView(adjust, weight());
            space(row);
            row.addView(keys);
        }
        observeRange(bar, min, change, n -> {
            number.setText(String.format(Locale.getDefault(), "%d%s", n, unit));
            preview.accept(n);
        });
        addSettingRow(parent, row);
    }

    private void range(LinearLayout parent, String title, int min, int max, int value, IntConsumer change) {
        range(parent, title, min, max, value, change, number -> {});
    }
    private SeekBar range(LinearLayout parent, String title, int min, int max, int value, IntConsumer change, IntConsumer preview) {
        return range(parent, title, min, max, value, change, preview, title);
    }
    private SeekBar range(LinearLayout parent, String title, int min, int max, int value,
                          IntConsumer change, IntConsumer preview, String captionText) {
        LinearLayout heading = row();
        TextView caption = label(captionText, 16, options.ink());
        heading.addView(caption, weight());
        space(heading);
        TextView amount = label(String.valueOf(value), 14, options.accent());
        amount.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        amount.setPadding(dp(10), dp(6), dp(10), dp(6));
        amount.setMinWidth(dp(20) + (int) Math.ceil(amount.getPaint().measureText(String.valueOf(max))));
        amount.setGravity(Gravity.CENTER);
        amount.setBackground(shape(options.background(), 10));
        heading.addView(amount);
        parent.addView(heading);
        gap(parent, 4);
        LinearLayout controls = row();
        SeekBar bar = new SeekBar(this);
        tintSeekBar(bar);
        bar.setMax(max - min); bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
        bar.setContentDescription(title);
        Button decrease = button("−", false, () -> {
            int next = Math.max(0, bar.getProgress() - 1); bar.setProgress(next); change.accept(min + next);
        });
        decrease.setContentDescription(tr("Уменьшить ", "Decrease ") + title);
        controls.addView(decrease, new LinearLayout.LayoutParams(dp(48), -2));
        space(controls);
        controls.addView(bar, new LinearLayout.LayoutParams(0, dp(48), 1));
        space(controls);
        Button increase = button("+", false, () -> {
            int next = Math.min(bar.getMax(), bar.getProgress() + 1); bar.setProgress(next); change.accept(min + next);
        });
        increase.setContentDescription(tr("Увеличить ", "Increase ") + title);
        controls.addView(increase, new LinearLayout.LayoutParams(dp(48), -2));
        observeRange(bar, min, change, n -> {
            amount.setText(String.valueOf(n));
            preview.accept(n);
        });
        parent.addView(controls); gap(parent, 16);
        return bar;
    }
    private void observeRange(SeekBar bar, int min, IntConsumer change, IntConsumer preview) {
        // Apply on release to keep dragging responsive while the reading text reflows.
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean tracking;
            public void onProgressChanged(SeekBar seek, int number, boolean user) {
                preview.accept(number + min);
                if (user && !tracking) change.accept(number + min);
            }
            public void onStartTrackingTouch(SeekBar seek) { tracking = true; }
            public void onStopTrackingTouch(SeekBar seek) { tracking = false; change.accept(seek.getProgress() + min); }
        });
    }
    private void toggle(LinearLayout parent, String title, boolean checked, java.util.function.Consumer<Boolean> change) {
        toggle(parent, title, null, checked, change);
    }

    private void toggle(LinearLayout parent, String title, String hint, boolean checked, java.util.function.Consumer<Boolean> change) {
        Button control = switchRow(parent, title, checked);
        if (hint != null) {
            SpannableString lines = new SpannableString(title + "\n" + hint);
            lines.setSpan(new android.text.style.ForegroundColorSpan(options.muted()), title.length() + 1,
                    lines.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            lines.setSpan(new android.text.style.RelativeSizeSpan(.875f), title.length() + 1,
                    lines.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (settingsOpen && settingsSection == Section.PAGING) {
                lines.setSpan(new android.text.style.TypefaceSpan("sans-serif-medium"), 0, title.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            control.setText(lines);
        }
        control.setOnClickListener(view -> {
            boolean enabled = !control.isSelected();
            control.setSelected(enabled);
            control.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, options.toggleIcon(this, enabled), null);
            change.accept(enabled);
        });
    }

    private Button switchRow(LinearLayout parent, String title, boolean checked) {
        Button control = button(title, false, () -> {});
        control.setBackground(options.tonalFeedback(shape(Color.TRANSPARENT, 12), getResources().getDisplayMetrics().density));
        control.setPaddingRelative(dp(4), dp(10), dp(4), dp(10));
        control.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        control.setContentDescription(title);
        control.setSelected(checked);
        control.setCompoundDrawablePadding(dp(16));
        control.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, options.toggleIcon(this, checked), null);
        control.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setContentDescription(control.getText());
                info.setCheckable(true);
                info.setChecked(host.isSelected());
            }
        });
        boolean readingMode = settingsOpen && settingsSection == Section.PAGING;
        control.setMinHeight(dp(readingMode ? 68 : 62));
        addSettingRow(parent, control);
        if (readingMode) {
            var params = (LinearLayout.LayoutParams) control.getLayoutParams();
            params.topMargin = params.bottomMargin = dp(4);
        }
        return control;
    }
    private ReaderDialogs dialogs() {
        return new ReaderDialogs(this, options);
    }
    private void message(String title, String message) {
        if (isDestroyed()) return;
        dialogs().setTitle(title).setMessage(message).setPositiveButton(android.R.string.ok, null).show();
    }
}
