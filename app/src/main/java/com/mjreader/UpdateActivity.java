package com.mjreader;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import dev.mjbase.foundation.MjDimensions;

/** Update settings and the download/installation flow. Transfers belong to DownloadManager. */
public class UpdateActivity extends Activity {
    private static final String EXTRA_OFFER = "com.mjreader.UPDATE_OFFER";
    private static final int INSTALL_PERMISSION = 3;
    private ReaderOptions theme;
    private ScrollView page;
    private LinearLayout releasePanel;
    private TextView available, status, remaining;
    private Button action, secondary, check, notifications;
    private AlertDialog transferDialog;
    private TextView transferPercent, transferBytes, transferStatus, transferEta;
    private ProgressBar transferProgress;
    private boolean dialogIsReady;
    private AppUpdates.Release release;
    private String message = "";
    private boolean busy, checking, polling, resumed, ready, failed, verifying;
    private boolean offerOnly, openCompletedOffer, manualTransfer, waitingForPermission, installOnResume;
    private int percent = -1, generation;
    private long bytes = -1, verifiedId = -1, etaSeconds = -1;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AppUpdates.DownloadEta downloadEta = new AppUpdates.DownloadEta();
    private final SharedPreferences.OnSharedPreferenceChangeListener changed = (prefs, key) -> {
        if (isDestroyed() || "download".equals(key) && busy) return;
        if ("download".equals(key)) {
            generation++;
            ready = false; failed = false; verifiedId = -1; percent = -1; bytes = -1; verifying = false;
            poll(); update();
        } else if (("release".equals(key) || "checked".equals(key)) && !busy && downloadId() < 0) {
            loadRelease();
            update();
        }
    };
    private final Runnable refresh = new Runnable() {
        @Override public void run() { poll(); if (resumed) handler.postDelayed(this, 1000); }
    };

    static Intent offer(Context context, AppUpdates.Release release) throws org.json.JSONException {
        return new Intent(context, UpdateActivity.class).putExtra(EXTRA_OFFER, release.json().toString());
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        theme = ReaderOptions.load(getSharedPreferences("reader", 0), null);
        offerOnly = getIntent().hasExtra(EXTRA_OFFER);
        if (state != null) {
            manualTransfer = state.getBoolean("manualTransfer");
            waitingForPermission = state.getBoolean("waitingForPermission");
            openCompletedOffer = state.getBoolean("openCompletedOffer");
            installOnResume = state.getBoolean("installOnResume");
        }
        if (offerOnly) {
            try {
                release = AppUpdates.decode(getIntent().getStringExtra(EXTRA_OFFER));
                if (AppUpdates.compare(release.version(), AppUpdates.version(this)) <= 0) { finish(); return; }
            } catch (Exception e) { finish(); return; }
            UpdateBackground.dismissNotification(this);
        } else {
            loadRelease();
            render();
        }
        AppUpdates.prefs(this).registerOnSharedPreferenceChangeListener(changed);
        if (state == null && offerOnly) act(true);
    }
    private void loadRelease() {
        release = AppUpdates.available(this);
        if (AppUpdates.prefs(this).getLong("checked", 0) > 0)
            message = release == null ? tr("Обновлений нет", "No updates available")
                    : tr("Проверка завершена", "Update check complete");
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("manualTransfer", manualTransfer);
        state.putBoolean("waitingForPermission", waitingForPermission);
        state.putBoolean("openCompletedOffer", openCompletedOffer);
        state.putBoolean("installOnResume", installOnResume);
        super.onSaveInstanceState(state);
    }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        update();
        if (installOnResume) {
            installOnResume = false;
            if (ready) act(); else openCompletedOffer = true;
        }
        handler.post(refresh);
    }
    @Override protected void onPause() {
        resumed = false;
        downloadEta.clear();
        etaSeconds = -1;
        handler.removeCallbacks(refresh);
        super.onPause();
    }
    @Override protected void onDestroy() {
        closeTransfer();
        handler.removeCallbacksAndMessages(null);
        AppUpdates.prefs(this).unregisterOnSharedPreferenceChangeListener(changed);
        super.onDestroy();
    }
    private String tr(String ru, String en) {
        return getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? ru : en;
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void render() {
        LinearLayout root = column();
        root.setBackgroundColor(theme.background());
        getWindow().setBackgroundDrawable(new ColorDrawable(theme.background()));
        getWindow().getDecorView().setSystemUiVisibility(theme.light()
                ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int gutter = Math.max(20,
                    (getResources().getConfiguration().screenWidthDp - MjDimensions.CONTENT_MAX_WIDTH_DP) / 2);
            view.setPadding(dp(gutter) + insets.getSystemWindowInsetLeft(), dp(8) + insets.getSystemWindowInsetTop(),
                    dp(gutter) + insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout header = row();
        Button back = ReaderNavigation.readingItem(this, theme, tr("Назад", "Back"), "back", this::finish);
        LayerDrawable backShape = new LayerDrawable(new Drawable[]{
                theme.tonalFeedback(shape(theme.surface(), 24), getResources().getDisplayMetrics().density),
                new ReaderIcon(this, "back", theme.ink())
        });
        backShape.setLayerSize(1, dp(24), dp(24));
        backShape.setLayerGravity(1, Gravity.CENTER);
        back.setBackground(backShape);
        int minTarget = dp(MjDimensions.MIN_TOUCH_TARGET_DP);
        header.addView(back, new LinearLayout.LayoutParams(minTarget, minTarget));
        TextView title = heading(tr("Обновление MJReader", "MJReader update"), 22);
        title.setPaddingRelative(dp(12), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setId(android.R.id.list);
        page = scroll;
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        scroll.setClipToPadding(false);
        LinearLayout content = column();
        content.setPadding(0, dp(24), 0, dp(16));
        scroll.addView(content);

        LinearLayout installed = card(content, 20);
        LinearLayout identity = row();
        ImageView icon = icon("update", theme.accent());
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setBackground(shape(theme.selection(), MjDimensions.MEDIUM_CORNER_RADIUS_DP));
        identity.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout version = column();
        version.setPaddingRelative(dp(16), 0, 0, 0);
        version.addView(heading("MJReader", 21));
        TextView installedVersion = text(tr("Установлена ", "Installed ")
                + buildLabel(AppUpdates.version(this), AppUpdates.installedCode(this)), 14, theme.muted());
        installedVersion.setPadding(0, dp(4), 0, 0);
        version.addView(installedVersion);
        identity.addView(version, new LinearLayout.LayoutParams(0, -2, 1));
        installed.addView(identity);

        LinearLayout checks = card(content, 20);
        LinearLayout checkTitle = row();
        checkTitle.addView(icon("history", theme.accent()), new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView titleText = heading(tr("Проверка обновлений", "Check for updates"), 16);
        titleText.setPaddingRelative(dp(12), 0, 0, 0);
        checkTitle.addView(titleText, new LinearLayout.LayoutParams(0, -2, 1));
        checks.addView(checkTitle);
        gap(checks, 16);
        LinearLayout toggle = row();
        toggle.setPaddingRelative(dp(16), dp(8), dp(16), dp(8));
        LinearLayout toggleText = column();
        TextView automaticLabel = text(tr("Автопроверка", "Automatic checks"), 16, theme.ink());
        TextView automaticDescription = text(tr("Проверять и скачивать в фоне", "Check and download in the background"), 14, theme.muted());
        toggleText.addView(automaticLabel); toggleText.addView(automaticDescription);
        toggle.addView(toggleText, new LinearLayout.LayoutParams(0, -2, 1));
        Button automatic = button("", false, () -> {});
        automatic.setPadding(0, 0, 0, 0);
        automatic.setMinimumWidth(dp(MjDimensions.PRIMARY_ACTION_HEIGHT_DP));
        automatic.setContentDescription(automaticLabel.getText() + ". " + automaticDescription.getText());
        automaticLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        automaticDescription.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        drawSwitch(automatic, AppUpdates.prefs(this).getBoolean("automatic", true));
        automatic.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(host.isSelected());
                info.setSelected(false);
            }
        });
        automatic.setOnClickListener(view -> {
            boolean checked = !view.isSelected();
            drawSwitch(automatic, checked);
            AppUpdates.prefs(this).edit().putBoolean("automatic", checked).apply();
            UpdateBackground.schedule(this, checked);
            update();
        });
        toggle.setOnClickListener(v -> automatic.performClick());
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        toggle.addView(automatic, new LinearLayout.LayoutParams(dp(MjDimensions.PRIMARY_ACTION_HEIGHT_DP), minTarget));
        checks.addView(toggle);
        gap(checks, 12);
        LinearLayout hint = row();
        hint.setGravity(Gravity.TOP);
        hint.setPadding(dp(12), dp(12), dp(12), dp(12));
        hint.setBackground(shape(theme.surfaceHigh(), 8));
        hint.addView(icon("info", theme.muted()), new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView hintText = text(tr("MJReader скачивает APK в фоне по нетарифицируемой сети и сообщает, когда он готов. Android попросит подтвердить установку.",
                "MJReader downloads the APK in the background on an unmetered network and notifies you when it’s ready. Android will ask you to confirm installation."), 12, theme.muted());
        hintText.setPaddingRelative(dp(10), 0, 0, 0);
        hint.addView(hintText, new LinearLayout.LayoutParams(0, -2, 1));
        checks.addView(hint);
        notifications = button(tr("Разрешить уведомления", "Allow notifications"), false, this::allowNotifications);
        addAction(checks, notifications, 12);
        check = button(tr("Проверить сейчас", "Check now"), true, this::checkNow);
        addAction(checks, check, 12);

        LinearLayout links = card(content, 0);
        LinearLayout releases = row();
        releases.setMinimumHeight(dp(64));
        releases.setPaddingRelative(dp(16), dp(8), dp(16), dp(8));
        releases.setBackground(theme.tonalFeedback(shape(theme.surface(), MjDimensions.MEDIUM_CORNER_RADIUS_DP),
                getResources().getDisplayMetrics().density));
        releases.setFocusable(true);
        releases.addView(icon("external", theme.accent()), new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout linkLabel = column();
        linkLabel.setPaddingRelative(dp(12), 0, dp(12), 0);
        linkLabel.addView(heading("GitHub Releases", 16));
        linkLabel.addView(text(tr("Все версии и APK", "All versions and APKs"), 14, theme.muted()));
        releases.addView(linkLabel, new LinearLayout.LayoutParams(0, -2, 1));
        releases.addView(icon("next", theme.muted()), new LinearLayout.LayoutParams(dp(24), dp(24)));
        releases.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdates.RELEASES))); }
            catch (ActivityNotFoundException e) { Toast.makeText(this, tr("Браузер недоступен", "Browser unavailable"), Toast.LENGTH_SHORT).show(); }
        });
        links.addView(releases);

        releasePanel = column();
        content.addView(releasePanel);
        available = heading("", 16);
        available.setTextColor(theme.accent());
        releasePanel.addView(available);
        remaining = text("", 14, theme.muted());
        releasePanel.addView(remaining);
        action = button("", true, this::act);
        addAction(releasePanel, action, 8);
        secondary = button("", false, () -> {
            if (ready) actDownloadAgain(); else cancelDownload();
        });
        addAction(releasePanel, secondary, 8);
        status = text("", 14, theme.muted());
        status.setPadding(0, dp(12), 0, 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status);

        setContentView(root);
        root.requestApplyInsets();
        ReaderOptions.observeWindow(root, () -> {
            int y = scroll.getScrollY();
            render();
            page.post(() -> page.scrollTo(0, y));
        });
        update();
    }

    private String buildLabel(String version, long code) {
        return code > 0 ? version + tr(" · сборка ", " · build ") + code : version;
    }
    private void drawSwitch(Button control, boolean checked) {
        control.setSelected(checked);
        Drawable toggle = theme.toggleIcon(this, checked);
        toggle.setBounds(0, 0, dp(52), dp(32));
        control.setCompoundDrawablesRelative(toggle, null, null, null);
    }
    private void allowNotifications() {
        SharedPreferences prefs = AppUpdates.prefs(this);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !prefs.getBoolean("requestedNotifications", false)) {
            prefs.edit().putBoolean("requestedNotifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 4);
        } else {
            NotificationChannel channel = getSystemService(NotificationManager.class).getNotificationChannel(UpdateBackground.CHANNEL);
            Intent settings = channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE
                    ? new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, UpdateBackground.CHANNEL)
                    : new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            try { startActivity(settings.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())); }
            catch (ActivityNotFoundException e) { Toast.makeText(this, tr("Настройки недоступны", "Settings unavailable"), Toast.LENGTH_SHORT).show(); }
        }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 4) update();
    }
    private LinearLayout column() {
        LinearLayout group = new LinearLayout(this); group.setOrientation(LinearLayout.VERTICAL); return group;
    }
    private LinearLayout row() {
        LinearLayout group = new LinearLayout(this); group.setGravity(Gravity.CENTER_VERTICAL); group.setBaselineAligned(false); return group;
    }
    private LinearLayout card(LinearLayout parent, int padding) {
        LinearLayout group = column();
        group.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        group.setBackground(shape(theme.surface(), MjDimensions.MEDIUM_CORNER_RADIUS_DP));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.bottomMargin = dp(12);
        parent.addView(group, params); return group;
    }
    private void gap(LinearLayout group, int height) { group.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height))); }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable(); background.setColor(color); background.setCornerRadius(dp(radius)); return background;
    }
    private ImageView icon(String name, int color) {
        ImageView view = new ImageView(this); view.setImageDrawable(new ReaderIcon(this, name, color));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); return view;
    }
    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color); return view;
    }
    private TextView heading(String value, int size) {
        TextView heading = text(value, size, theme.ink()); heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        return heading;
    }
    private Button button(String label, boolean primary, Runnable click) {
        Button button = new Button(this);
        button.setText(label); button.setTextSize(16); button.setAllCaps(false);
        button.setMinHeight(dp(primary ? MjDimensions.PRIMARY_ACTION_HEIGHT_DP : MjDimensions.MIN_TOUCH_TARGET_DP));
        button.setGravity(Gravity.CENTER);
        button.setTextColor(primary ? theme.onAccent() : theme.ink());
        button.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
        button.setStateListAnimator(null); button.setElevation(0);
        GradientDrawable surface = shape(primary ? theme.accent() : Color.TRANSPARENT,
                MjDimensions.MEDIUM_CORNER_RADIUS_DP);
        float density = getResources().getDisplayMetrics().density;
        button.setBackground(primary ? theme.feedback(surface, density) : theme.tonalFeedback(surface, density));
        button.setOnClickListener(v -> click.run()); return button;
    }
    private void addAction(LinearLayout parent, Button button, int spacing) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2); layout.topMargin = dp(spacing);
        parent.addView(button, layout);
    }

    private long downloadId() { return AppUpdates.prefs(this).getLong("download", -1); }
    private String installLabel() {
        return getPackageManager().canRequestPackageInstalls() ? tr("Установить обновление", "Install update")
                : tr("Разрешить установку", "Allow installation");
    }
    private String etaLabel() {
        return etaSeconds < 0 ? "" : getString(R.string.update_time_remaining, android.text.format.DateUtils.formatElapsedTime(etaSeconds));
    }
    private boolean fixateTransfer() {
        return manualTransfer && !failed && (busy || downloadId() >= 0);
    }
    private void update() {
        if (status != null) {
            boolean active = downloadId() >= 0 && !ready && !failed;
            releasePanel.setVisibility(release != null ? View.VISIBLE : View.GONE);
            if (release != null) available.setText(buildLabel(release.version() + tr(" доступна", " available"), release.versionCode()) + " · "
                    + Formatter.formatShortFileSize(this, release.size()));
            status.setVisibility(message.isBlank() ? View.GONE : View.VISIBLE);
            if (!message.contentEquals(status.getText())) status.setText(message);
            status.setTextColor(failed ? theme.error() : theme.muted());
            remaining.setVisibility(active && !etaLabel().isEmpty() ? View.VISIBLE : View.GONE);
            if (active) remaining.setText(etaLabel());
            check.setText(checking ? tr("Проверяем…", "Checking…") : tr("Проверить сейчас", "Check now"));
            check.setEnabled(!busy && !active);
            action.setText(ready ? installLabel() : failed ? tr("Повторить загрузку", "Retry download")
                    : tr("Скачать обновление", "Download update"));
            action.setEnabled(!busy);
            action.setVisibility(active ? View.GONE : View.VISIBLE);
            secondary.setText(ready ? tr("Скачать заново", "Download again") : tr("Отменить загрузку", "Cancel download"));
            secondary.setVisibility(downloadId() >= 0 ? View.VISIBLE : View.GONE);
            secondary.setEnabled(!busy);
            notifications.setVisibility(AppUpdates.prefs(this).getBoolean("automatic", true)
                    && !UpdateBackground.notificationsAllowed(this) ? View.VISIBLE : View.GONE);
        }
        if (resumed && !isFinishing() && fixateTransfer() && release != null && !openCompletedOffer) {
            if (transferDialog == null || dialogIsReady != ready) showTransfer();
            if (!ready) {
                transferPercent.setText(Math.max(0, percent) + "%");
                transferProgress.setProgress(Math.max(0, percent));
                transferProgress.setIndeterminate(percent < 0);
                transferBytes.setText(Formatter.formatShortFileSize(this, Math.max(0, bytes)) + " / "
                        + Formatter.formatShortFileSize(this, release.size()));
                transferEta.setText(etaLabel());
                transferEta.setVisibility(etaSeconds < 0 ? View.GONE : View.VISIBLE);
                transferStatus.setText(verifying ? tr("Проверяем APK и подпись…", "Verifying APK and signature…")
                        : tr("Проверим APK после загрузки.", "The APK will be verified after download."));
            } else {
                transferDialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(installLabel());
                transferDialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!busy);
            }
        } else if (!fixateTransfer()) closeTransfer();
        if (offerOnly && failed && resumed && transferDialog == null && !isFinishing()) {
            transferDialog = new ReaderDialogs(this, theme).setTitle(tr("Обновление не установлено", "Update could not be installed"))
                    .setMessage(message).setNegativeButton(tr("Позже", "Later"), (d, which) -> finish())
                    .setPositiveButton(tr("Повторить загрузку", "Retry download"), (d, which) -> actDownloadAgain()).show();
            transferDialog.setOnCancelListener(d -> finish());
        }
    }
    private void showTransfer() {
        closeTransfer();
        dialogIsReady = ready;
        ReaderDialogs dialog = new ReaderDialogs(this, theme);
        if (ready) {
            dialog.setTitle(tr("Обновление готово", "Update ready"))
                    .setMessage(tr("MJReader %s готов к установке. Подтвердите её в Android.",
                            "MJReader %s is ready to install. Confirm installation in Android.").replace("%s", release.version()))
                    .setNegativeButton(tr("Позже", "Later"), (d, which) -> dismissTransfer())
                    .setProminentAction()
                    .setPositiveButton(installLabel(), null);
        } else {
            LinearLayout content = column();
            transferPercent = heading("", 28);
            transferPercent.setTag("update-download-percent");
            content.addView(transferPercent);
            gap(content, 12);
            transferProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            transferProgress.setTag("update-download-progress");
            transferProgress.setMax(100);
            transferProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(theme.accent()));
            transferProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(theme.background()));
            content.addView(transferProgress, new LinearLayout.LayoutParams(-1, dp(8)));
            gap(content, 12);
            transferBytes = text("", 14, theme.muted()); content.addView(transferBytes);
            transferEta = text("", 14, theme.muted()); content.addView(transferEta);
            gap(content, 12);
            transferStatus = text("", 14, theme.muted()); content.addView(transferStatus);
            dialog.setTitle(tr("Загрузка MJReader ", "Downloading MJReader ") + release.version()).setView(content)
                    .setDismissible(false)
                    .setPositiveButton(tr("Отменить загрузку", "Cancel download"), (d, which) -> cancelDownload());
        }
        transferDialog = dialog.show();
        if (ready) {
            transferDialog.setOnCancelListener(d -> dismissTransfer());
            transferDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> act());
        }
    }
    private void closeTransfer() {
        if (transferDialog == null) return;
        transferDialog.dismiss();
        transferDialog = null;
    }
    private void dismissTransfer() {
        manualTransfer = false;
        closeTransfer();
        if (offerOnly) finish();
    }
    private void cancelDownload() {
        manualTransfer = false;
        closeTransfer();
        busy = true; generation++; update();
        AppUpdates.WORKER.execute(() -> {
            try {
                AppUpdates.cancel(getApplicationContext());
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false; ready = false; failed = false; verifiedId = -1; percent = -1; bytes = -1;
                    message = tr("Загрузка отменена", "Download cancelled");
                    if (offerOnly) finish(); else update();
                });
            } catch (RuntimeException error) {
                error(tr("Не удалось отменить загрузку", "Could not cancel download"));
            }
        });
    }
    private void checkNow() {
        checking = true; busy = true; generation++;
        message = tr("Проверяем обновления…", "Checking for updates…");
        update();
        Context context = getApplicationContext();
        AppUpdates.WORKER.execute(() -> {
            try {
                AppUpdates.Release found = AppUpdates.check(context);
                AppUpdates.Release pending = AppUpdates.pending(context);
                boolean clear = pending != null && (found == null || !found.sameAsset(pending));
                if (clear) AppUpdates.clearDownload(context);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    checking = false; busy = false; release = found;
                    if (clear) { ready = false; verifiedId = -1; }
                    if (downloadId() < 0) failed = false;
                    message = found == null ? tr("Обновлений нет", "No updates available")
                            : tr("Проверка завершена", "Update check complete");
                    update();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    checking = false; busy = false;
                    message = tr("Не удалось проверить обновления. Проверьте сеть и повторите попытку.",
                            "Could not check for updates. Check your connection and retry.");
                    update();
                });
            }
        });
    }
    private void act() { act(false); }
    private void act(boolean fromOffer) {
        if (release == null || busy || waitingForPermission) return;
        if (ready) {
            if (getPackageManager().canRequestPackageInstalls()) verifyAndInstall();
            else allowInstallation();
        } else {
            startDownload(fromOffer);
        }
    }
    private void actDownloadAgain() {
        closeTransfer();
        startDownload(false);
    }
    private void startDownload(boolean fromOffer) {
        if (release == null || busy) return;
        Context context = getApplicationContext();
        AppUpdates.Release selected = release;
        busy = true; failed = false; ready = false; generation++;
        update();
        AppUpdates.WORKER.execute(() -> {
            try {
                long current = AppUpdates.prefs(context).getLong("download", -1);
                boolean matching = fromOffer && selected.sameAsset(AppUpdates.pending(context));
                int state = matching ? AppUpdates.downloadStatus(context, current) : 0;
                boolean attached = state != 0 && state != DownloadManager.STATUS_FAILED;
                if (!attached) AppUpdates.download(context, selected);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    busy = false; ready = false; failed = false; verifying = false;
                    verifiedId = -1; percent = -1; bytes = -1; etaSeconds = -1;
                    openCompletedOffer = state == DownloadManager.STATUS_SUCCESSFUL;
                    manualTransfer = true;
                    message = tr("Загрузка обновления…", "Downloading update…");
                    update(); poll();
                });
            } catch (Exception e) {
                error(tr("Не удалось начать загрузку. Повторите попытку.", "Could not start the download. Try again."));
            }
        });
    }
    private void allowInstallation() {
        try {
            Intent permission = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
            if (offerOnly) {
                waitingForPermission = true;
                startActivityForResult(permission, INSTALL_PERMISSION);
            } else startActivity(permission);
        } catch (ActivityNotFoundException e) {
            waitingForPermission = false;
            error(tr("Настройки установки недоступны", "Installation settings unavailable"));
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != INSTALL_PERMISSION) return;
        waitingForPermission = false;
        if (!getPackageManager().canRequestPackageInstalls()) { dismissTransfer(); return; }
        installOnResume = true;
        if (resumed) {
            installOnResume = false;
            if (ready) act(); else openCompletedOffer = true;
        }
    }
    private void verifyAndInstall() {
        Context context = getApplicationContext();
        AppUpdates.Release selected = release;
        long id = downloadId();
        busy = true; generation++; update();
        AppUpdates.WORKER.execute(() -> {
            try {
                AppUpdates.verify(context, selected);
                Uri uri = context.getSystemService(DownloadManager.class).getUriForDownloadedFile(id);
                if (uri == null) throw new java.io.IOException("Missing download");
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    busy = false;
                    if (!resumed || id != downloadId()) { update(); return; }
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                        UpdateBackground.dismissNotification(this);
                        dismissTransfer();
                    } catch (ActivityNotFoundException | SecurityException e) {
                        error(tr("Установщик Android недоступен", "Android installer unavailable"));
                    }
                });
            } catch (Exception e) { error(tr("Не удалось проверить APK. Скачайте обновление заново.",
                    "Could not verify the APK. Download the update again.")); }
        });
    }
    private void poll() {
        long id = downloadId(); if (id < 0 || polling || busy || id == verifiedId || failed) return;
        polling = true; int request = generation; Context context = getApplicationContext();
        AppUpdates.WORKER.execute(() -> {
            String result; boolean complete = false, failure = false; AppUpdates.Release pending = null;
            int downloaded = -1;
            long runningBytes = -1, runningTotal = -1, sampledAt = 0;
            try {
                pending = AppUpdates.decode(AppUpdates.prefs(context).getString("pending", ""));
                if (AppUpdates.compare(pending.version(), AppUpdates.version(context)) <= 0) {
                    AppUpdates.clearDownload(context); result = tr("Обновление установлено", "Update installed"); pending = null;
                } else try (Cursor cursor = context.getSystemService(DownloadManager.class).query(new DownloadManager.Query().setFilterById(id))) {
                    if (cursor == null || !cursor.moveToFirst()) throw new java.io.IOException("Download missing");
                    int state = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                    long done = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                    long total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                    if (done > pending.size()) { AppUpdates.cancel(context); throw new java.io.IOException("APK too large"); }
                    if (done >= 0 && state != DownloadManager.STATUS_PENDING) {
                        downloaded = (int) (done * 100 / pending.size());
                        runningBytes = done;
                    }
                    if (state == DownloadManager.STATUS_RUNNING && total == pending.size()) {
                        runningBytes = done;
                        runningTotal = total;
                        sampledAt = SystemClock.elapsedRealtime();
                    }
                    if (state == DownloadManager.STATUS_SUCCESSFUL) {
                        runOnUiThread(() -> {
                            if (isDestroyed() || request != generation) return;
                            verifying = true;
                            percent = 100;
                            bytes = done;
                            message = tr("Проверяем APK и подпись…", "Verifying APK and signature…"); update();
                        });
                        UpdateBackground.verifyCompleted(context, id);
                        if (AppUpdates.prefs(context).getLong("verified", -1) != id) throw new java.io.IOException("Unverified download");
                        complete = true;
                        result = tr("APK проверен. Подтвердите установку в Android.", "APK verified. Confirm installation in Android.");
                    } else if (state == DownloadManager.STATUS_FAILED) { failure = true; result = tr("Загрузка не удалась. Попробуйте снова.", "Download failed. Please retry."); }
                    else if (state == DownloadManager.STATUS_PAUSED) result = tr("Загрузка ожидает сеть или повторную попытку…", "Waiting for a connection or retry…");
                    else result = downloaded < 0 ? tr("Ожидаем загрузку…", "Waiting to download…")
                            : tr("Загрузка: ", "Downloading: ") + downloaded + "%";
                }
            } catch (Exception e) { failure = true; result = tr("Проверка обновления не пройдена. Повторите загрузку.", "Update verification failed. Download it again."); }
            String label = result; boolean verified = complete, rejected = failure; AppUpdates.Release selected = pending; int done = downloaded;
            long bytes = runningBytes, total = runningTotal, now = sampledAt;
            runOnUiThread(() -> { polling = false; if (isDestroyed() || request != generation) return;
                if (selected != null || !rejected) release = selected;
                ready = verified; failed = rejected; verifying = false; percent = done; this.bytes = bytes;
                if (verified) verifiedId = id;
                etaSeconds = resumed ? downloadEta.sample(id, now, bytes, total) : -1;
                message = label;
                if (openCompletedOffer) {
                    openCompletedOffer = false;
                    if (verified && resumed && !isFinishing()) {
                        manualTransfer = false;
                        act();
                    } else update();
                } else {
                    update();
                }
            });
        });
    }
    private void error(String label) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            busy = false; ready = false; failed = true; verifying = false; message = label;
            update();
        });
    }
}
