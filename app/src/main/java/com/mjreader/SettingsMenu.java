package com.mjreader;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.EnumMap;
import java.util.function.Consumer;

import dev.mjbase.foundation.MjSettingsDimensions;
import dev.mjbase.foundation.MjSettingsViews;

/** The same links form the phone overview and the persistent list on wide windows. */
final class SettingsMenu {
    enum Section { TEXT, LAYOUT, PAGING, DISPLAY, RSVP, PAUSES, LIBRARY, UPDATES }

    private final Context context;
    private final ReaderOptions options;
    private final SharedPreferences prefs;
    private final Consumer<Section> open;
    private final EnumMap<Section, MjSettingsViews.Link> links = new EnumMap<>(Section.class);

    SettingsMenu(Context context, ReaderOptions options, SharedPreferences prefs, Consumer<Section> open) {
        this.context = context;
        this.options = options;
        this.prefs = prefs;
        this.open = open;
    }

    static boolean split(Context context) {
        var config = context.getResources().getConfiguration();
        return config.screenWidthDp >= 760 && config.screenHeightDp >= 500
                && config.screenWidthDp / config.fontScale >= 700;
    }

    /** The dedicated update activity returns navigation to the existing reader task. */
    static View updatesIndex(Activity screen, ReaderOptions options) {
        SettingsMenu menu = new SettingsMenu(screen, options, screen.getSharedPreferences("reader", 0), section -> {
            if (section != Section.UPDATES) {
                screen.setResult(Activity.RESULT_OK, new Intent().putExtra("section", section.name()));
                screen.finish();
            }
        });
        LinearLayout index = new LinearLayout(screen);
        index.setOrientation(LinearLayout.VERTICAL);
        index.setPadding(menu.dp(8), menu.dp(8), 0, 0);
        TextView title = new TextView(screen);
        title.setText(R.string.settings);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(options.ink());
        title.setTextSize(30);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setMinimumHeight(menu.dp(56));
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        index.addView(title);
        ScrollView scroll = new ScrollView(screen);
        LinearLayout page = new LinearLayout(screen);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, menu.dp(8), 0, menu.dp(12));
        menu.populate(page, true, Section.UPDATES);
        scroll.addView(page);
        index.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        ReaderNavigation.add(index, scroll, scroll, options, ReaderNavigation.Tab.SETTINGS, (tab, motion) -> {
            screen.setResult(Activity.RESULT_OK, new Intent().putExtra("tab", tab.name()));
            screen.finish();
        });
        return index;
    }

    private String tr(String ru, String en) {
        return tr(context, ru, en);
    }

    private static String tr(Context context, String ru, String en) {
        return context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? ru : en;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    String title(Section section) {
        return switch (section) {
            case TEXT -> tr("Шрифт и интервалы", "Font & size");
            case LAYOUT -> tr("Поля и абзацы", "Margins & paragraphs");
            case PAGING -> tr("Режим чтения", "Reading mode");
            case DISPLAY -> tr("Тема и экран", "Theme & screen");
            case RSVP -> tr("По одному слову", "One word at a time");
            case PAUSES -> tr("Паузы и запуск", "Pauses & startup");
            case LIBRARY -> context.getString(R.string.library);
            case UPDATES -> tr("Обновления", "Updates");
        };
    }

    String[] fonts() {
        return new String[]{tr("С засечками", "Serif"), tr("Без засечек", "Sans serif"),
                tr("Моноширинный", "Monospace"), "Roboto"};
    }
    String[] alignment() {
        return new String[]{tr("По левому краю", "Start"), tr("По ширине", "Justified"), tr("По центру", "Centered")};
    }
    static String[] themes(Context context) {
        return new String[]{tr(context, "Тёмная", "Dark"), tr(context, "Сумерки", "Dusk"),
                tr(context, "Светлая", "Light"), tr(context, "Сепия", "Sepia")};
    }
    String[] accents() {
        return new String[]{tr("Розовый", "Pink"), tr("Лёд", "Ice"), tr("Лаванда", "Lavender"), tr("Янтарь", "Amber")};
    }
    String[] modes() { return new String[]{tr("Прокрутка", "Scroll"), tr("Страницы", "Pages")}; }
    String[] sorts() {
        return new String[]{tr("Последнее открытие", "Last opened"), tr("По названию", "Title"), tr("Дата добавления", "Date added")};
    }

    private String summary(Section section) {
        return switch (section) {
            case TEXT -> fonts()[options.fontIndex()] + " · " + options.number("size", prefs.getInt("typeSize", 21))
                    + " sp · " + options.number("line", 150) + "%";
            case LAYOUT -> tr("Поля ", "Margins ") + options.number("margin", 8) + " dp · "
                    + alignment()[Math.max(0, Math.min(2, options.number("alignment", 0)))];
            case PAGING -> modes()[options.flag("pages", false) ? 1 : 0];
            case DISPLAY -> themes(context)[options.themeIndex()] + " · " + accents()[options.accentIndex()];
            case RSVP -> options.number("speed", prefs.getInt("speed", 300)) + tr(" слов/мин", " words/min");
            case LIBRARY -> {
                int width = context.getResources().getConfiguration().screenWidthDp - 40 - ReaderNavigation.railWidth(context);
                boolean grid = prefs.getBoolean("grid", width >= 540);
                yield (grid ? tr("Сетка", "Grid") : tr("Список", "List")) + " · "
                        + sorts()[Math.max(0, Math.min(2, prefs.getInt("sort", 0)))];
            }
            case UPDATES -> {
                AppUpdates.Release update = AppUpdates.available(context);
                yield update == null ? tr("Версия ", "Version ") + AppUpdates.version(context)
                        : tr("Доступна версия ", "Available version ") + update.version();
            }
            case PAUSES -> tr("Знаки препинания и длинные слова", "Punctuation and long words");
        };
    }

    void refresh(Section section) {
        var row = links.get(section);
        if (row != null) row.setValue(summary(section));
    }

    void heading(LinearLayout page, String title) {
        TextView label = new TextView(context);
        label.setText(title);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setTextColor(options.accent());
        label.setTextSize(17);
        if (Build.VERSION.SDK_INT >= 28) label.setAccessibilityHeading(true);
        label.setPadding(dp(4), page.getChildCount() == 0 ? 0 : dp(16), 0, dp(8));
        page.addView(label);
    }

    LinearLayout group(LinearLayout page, String title) {
        heading(page, title);
        LinearLayout card = MjSettingsViews.addCard(page, options.surface());
        ((LinearLayout.LayoutParams) card.getLayoutParams()).topMargin = 0;
        card.setPadding(dp(12), 0, dp(12), 0);
        return card;
    }

    MjSettingsViews.Link link(Section section, String icon, boolean selected) {
        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(dp(MjSettingsDimensions.LINK_RADIUS_DP));
        normal.setColor(selected ? options.settingsSelection() : Color.TRANSPARENT);
        var row = new MjSettingsViews.Link(context, title(section), summary(section),
                new ReaderIcon(context, icon, options.accent()),
                new InsetDrawable(new ReaderIcon(context, "next", options.muted()), dp(2)),
                selected ? options.accent() : options.ink(), options.muted(),
                options.tonalFeedback(normal, context.getResources().getDisplayMetrics().density),
                v -> open.accept(section));
        if (section != Section.PAUSES) {
            // Keep the 24 dp leading icon and 20 dp chevron aligned across both panes.
            row.setMinimumHeight(dp(62));
            row.setPaddingRelative(dp(16), dp(8), dp(14), dp(8));
            ((LinearLayout.LayoutParams) row.getChildAt(0).getLayoutParams()).setMarginEnd(dp(14));
        }
        row.setTag(section == Section.UPDATES ? "updates-entry" : section);
        row.setSelected(selected);
        links.put(section, row);
        return row;
    }

    private void add(LinearLayout group, Section section, String icon, Section selected) {
        if (group.getChildCount() > 0) {
            MjSettingsViews.addDivider(group, options.outline());
            View line = group.getChildAt(group.getChildCount() - 1);
            var divider = (LinearLayout.LayoutParams) line.getLayoutParams();
            divider.setMarginStart(dp(54));
            divider.setMarginEnd(dp(16));
        }
        group.addView(link(section, icon, selected == section), new LinearLayout.LayoutParams(-1, -2));
    }

    private LinearLayout menuGroup(LinearLayout page, String title) {
        LinearLayout card = group(page, title);
        card.setPadding(0, 0, 0, 0);
        ((GradientDrawable) card.getBackground()).setCornerRadius(dp(MjSettingsDimensions.LINK_RADIUS_DP));
        return card;
    }

    void populate(LinearLayout page, boolean app, Section selected) {
        LinearLayout reading = menuGroup(page, tr("Чтение", "Reading"));
        add(reading, Section.TEXT, "type", selected);
        add(reading, Section.LAYOUT, "page", selected);
        add(reading, Section.DISPLAY, "palette", selected);
        add(reading, Section.PAGING, "book", selected);
        add(reading, Section.RSVP, "speed", selected == Section.PAUSES ? Section.RSVP : selected);
        if (app) {
            LinearLayout application = menuGroup(page, tr("Приложение", "App"));
            add(application, Section.LIBRARY, "library", selected);
            add(application, Section.UPDATES, "update", selected);
        }
    }
}
