package com.mjreader;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.LinkedHashMap;
import java.util.Map;

/** Branded dialogs built from native views with the same color tokens as the reader. */
final class ReaderDialogs {
    private final Context context;
    private final ReaderOptions theme;
    private String title, message;
    private View custom, backdrop;
    private RectF spotlight;
    private CharSequence[] items;
    private String[] itemIcons;
    private boolean[] checked;
    private DialogInterface.OnClickListener itemClick;
    private int selectedItem = -1;
    private int sectionStart = -1;
    private String sectionTitle;
    private boolean dismissible = true, prominentAction, pinnedActions;
    private DialogInterface.OnMultiChoiceClickListener multiClick;
    private final Map<Integer, String> labels = new LinkedHashMap<>();
    private final Map<Integer, DialogInterface.OnClickListener> actions = new LinkedHashMap<>();

    ReaderDialogs(Context context, ReaderOptions theme) { this.context = context; this.theme = theme; }
    ReaderDialogs setTitle(String value) { title = value; return this; }
    ReaderDialogs setMessage(String value) { message = value; return this; }
    ReaderDialogs setBackdrop(View view, RectF anchor) { backdrop = view; spotlight = new RectF(anchor); return this; }
    ReaderDialogs setView(View value) { custom = value; return this; }
    ReaderDialogs setItems(CharSequence[] values, DialogInterface.OnClickListener click) {
        items = values; itemClick = click; return this;
    }
    ReaderDialogs setItems(CharSequence[] values, int selected, DialogInterface.OnClickListener click) {
        selectedItem = selected;
        return setItems(values, click);
    }
    ReaderDialogs setMultiChoiceItems(CharSequence[] values, boolean[] states, DialogInterface.OnMultiChoiceClickListener click) {
        items = values; checked = states.clone(); multiClick = click; return this;
    }
    ReaderDialogs setItemSection(int start, String title) {
        sectionStart = start; sectionTitle = title; return this;
    }
    ReaderDialogs setItemIcons(String[] icons) { itemIcons = icons.clone(); return this; }
    ReaderDialogs setDismissible(boolean value) { dismissible = value; return this; }
    ReaderDialogs setProminentAction() { prominentAction = true; return this; }
    ReaderDialogs pinActions() { pinnedActions = true; return this; }
    ReaderDialogs setPositiveButton(String text, DialogInterface.OnClickListener action) { return action(-1, text, action); }
    ReaderDialogs setNegativeButton(String text, DialogInterface.OnClickListener action) { return action(-2, text, action); }
    ReaderDialogs setNeutralButton(String text, DialogInterface.OnClickListener action) { return action(-3, text, action); }
    ReaderDialogs setPositiveButton(int resource, DialogInterface.OnClickListener action) { return action(-1, context.getString(resource), action); }
    ReaderDialogs setNegativeButton(int resource, DialogInterface.OnClickListener action) { return action(-2, context.getString(resource), action); }
    private ReaderDialogs action(int id, String text, DialogInterface.OnClickListener action) {
        labels.put(id, text); actions.put(id, action); return this;
    }
    AlertDialog show() {
        AlertDialog dialog = create();
        dialog.setCancelable(dismissible);
        dialog.show();
        return dialog;
    }
    AlertDialog create() {
        return new AlertDialog(context) {
            private final Map<Integer, Button> buttons = new LinkedHashMap<>();
            @Override public Button getButton(int which) { return buttons.get(which); }
            @Override protected void onCreate(Bundle state) {
                super.onCreate(state);
                LinearLayout page = new LinearLayout(context) {
                    @Override protected void onMeasure(int width, int height) {
                        int available = Math.min(MeasureSpec.getSize(height),
                                context.getResources().getDisplayMetrics().heightPixels - dp(64));
                        if (items != null) available = Math.min(available, dp(620));
                        super.onMeasure(width, MeasureSpec.makeMeasureSpec(Math.max(1, available), MeasureSpec.AT_MOST));
                    }
                };
                page.setTag("dialog-panel");
                page.setOrientation(LinearLayout.VERTICAL);
                var configuration = context.getResources().getConfiguration();
                int inset = configuration.screenWidthDp >= 400 && backdrop == null ? 20 : 16;
                page.setPadding(dp(inset), dp(12), dp(inset), dp(16));
                GradientDrawable panel = shape(backdrop == null ? theme.surfaceHigh() : theme.surface(), backdrop == null ? 28 : 24);
                if (backdrop != null) panel.setStroke(dp(1), theme.surfaceHigh());
                page.setBackground(panel);
                LinearLayout header = new LinearLayout(context);
                header.setGravity(Gravity.CENTER_VERTICAL); header.setBaselineAligned(false);
                header.setPaddingRelative(dp(4), 0, 0, 0);
                TextView heading = text(title == null ? "" : title, 22);
                heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                heading.setMaxLines(2); heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
                if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
                header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
                header.addView(new View(context), new LinearLayout.LayoutParams(dp(8), 1));
                // Only dismiss-only actions move to the header; saving/deleting stays explicit.
                int closeAction = labels.containsKey(-2) && actions.get(-2) == null && dismissLabel(labels.get(-2)) ? -2
                        : labels.size() == 1 && actions.get(-1) == null && "OK".equalsIgnoreCase(labels.get(-1)) ? -1 : 0;
                String closeLabel = closeAction == 0
                        ? (context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? "Закрыть" : "Close")
                        : labels.get(closeAction);
                Button close = control("");
                close.setTag("dialog-close"); close.setContentDescription(closeLabel); close.setTooltipText(closeLabel);
                close.setMinWidth(dp(48)); close.setMinimumWidth(dp(48)); close.setPadding(0, 0, 0, 0);
                LayerDrawable background = new LayerDrawable(new Drawable[]{
                        theme.tonalFeedback(shape(Color.TRANSPARENT, 24), context.getResources().getDisplayMetrics().density),
                        new ReaderIcon(context, "close", theme.ink())});
                background.setLayerSize(1, dp(24), dp(24)); background.setLayerGravity(1, Gravity.CENTER);
                close.setBackground(background); close.setOnClickListener(v -> cancel());
                if (closeAction != 0) buttons.put(closeAction, close);
                header.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
                if (!dismissible) close.setVisibility(View.GONE);
                page.addView(header, new LinearLayout.LayoutParams(-1, -2));
                gap(page, 8);
                LinearLayout body = column();
                ScrollView viewport = new ScrollView(context);
                viewport.setTag("dialog-scroll"); viewport.setClipToPadding(false);
                viewport.addView(body);
                page.addView(viewport, new LinearLayout.LayoutParams(-1, -2, 1));
                if (message != null) {
                    body.addView(text(message, 16));
                    if (custom != null || (items != null && items.length > 0)) gap(body, 12);
                }
                if (custom != null) body.addView(custom);
                if (items != null && items.length > 0) {
                    LinearLayout choices = column();
                    choices.setBackground(shape(theme.surface(), 16));
                    choices.setClipToOutline(true);
                    body.addView(choices, new LinearLayout.LayoutParams(-1, -2));
                    for (int i = 0; i < items.length; i++) {
                        if (i == sectionStart) {
                            TextView section = text(sectionTitle, 13);
                            section.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                            section.setTextColor(theme.muted());
                            section.setPaddingRelative(dp(12), dp(12), dp(12), dp(4));
                            if (android.os.Build.VERSION.SDK_INT >= 28) section.setAccessibilityHeading(true);
                            choices.addView(section);
                        }
                        int index = i;
                        Button item = control(items[i].toString());
                        item.setTag("dialog-item-" + i);
                        item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        item.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
                        String icon = itemIcons == null ? null : itemIcons[i];
                        styleItem(item, i == selectedItem || checked != null && checked[i], icon);
                        if (selectedItem >= 0 || checked != null) item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                            @Override public void onInitializeAccessibilityNodeInfo(View view, android.view.accessibility.AccessibilityNodeInfo info) {
                                super.onInitializeAccessibilityNodeInfo(view, info);
                                info.setClassName(checked == null ? RadioButton.class.getName() : CheckBox.class.getName());
                                info.setCheckable(true);
                                info.setChecked(view.isSelected());
                                info.setSelected(false);
                            }
                        });
                        item.setOnClickListener(view -> {
                            if (checked != null) {
                                checked[index] = !checked[index];
                                styleItem(item, checked[index], icon);
                                multiClick.onClick(this, index, checked[index]);
                            } else {
                                dismiss();
                                itemClick.onClick(this, index);
                            }
                        });
                        choices.addView(item, new LinearLayout.LayoutParams(-1, -2));
                        if (i == selectedItem) item.post(() -> viewport.scrollTo(0,
                                choices.getTop() + item.getTop() - (viewport.getHeight() - item.getHeight()) / 2));
                        if (i + 1 < items.length) {
                            View divider = new View(context);
                            divider.setBackgroundColor((theme.outline() & 0x00ffffff) | 0x2e000000);
                            choices.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
                        }
                    }
                }
                int actionCount = labels.size() - (closeAction == 0 ? 0 : 1);
                LinearLayout actionsHost = pinnedActions ? page : body;
                if (actionCount > 0) gap(actionsHost, pinnedActions ? 8 : 16);
                boolean horizontal = actionCount <= 2 && configuration.screenWidthDp >= 400 && configuration.fontScale < 1.6f;
                LinearLayout footer = column();
                if (horizontal) {
                    footer.setOrientation(LinearLayout.HORIZONTAL);
                    footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                }
                actionsHost.addView(footer, new LinearLayout.LayoutParams(-1, -2));
                for (int id : new int[]{-2, -3, -1}) if (labels.containsKey(id) && id != closeAction) {
                    Button button = control(labels.get(id));
                    button.setTextSize(14);
                    button.setGravity(Gravity.CENTER);
                    button.setCompoundDrawablesRelative(null, null, null, null);
                    float density = context.getResources().getDisplayMetrics().density;
                    if (id == -1 && prominentAction) {
                        button.setTextColor(theme.onAccent());
                        button.setBackground(theme.feedback(shape(theme.accent(), 24), density));
                    } else {
                        button.setTextColor(isDestructive(labels.get(id)) ? theme.error() : theme.accent());
                        button.setBackground(theme.tonalFeedback(shape(Color.TRANSPARENT, 12), density));
                    }
                    buttons.put(id, button);
                    button.setOnClickListener(v -> {
                        DialogInterface.OnClickListener listener = actions.get(id);
                        if (listener != null) listener.onClick(this, id);
                        dismiss();
                    });
                    if (footer.getChildCount() > 0) footer.addView(new View(context), new LinearLayout.LayoutParams(horizontal ? dp(8) : 1, horizontal ? 1 : dp(8)));
                    LinearLayout.LayoutParams placement = horizontal && actionCount == 2
                            ? new LinearLayout.LayoutParams(0, -2, 1)
                            : new LinearLayout.LayoutParams(horizontal ? -2 : -1, -2);
                    footer.addView(button, placement);
                }
                if (backdrop == null) setContentView(page);
                else {
                    page.setTag("note-card"); page.setClickable(true); page.setElevation(dp(12));
                    FrameLayout overlay = new FrameLayout(context) {
                        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                            backdrop.layout(0, 0, getWidth(), getHeight());
                            int[] origin = new int[2]; getLocationOnScreen(origin);
                            RectF anchor = new RectF(spotlight); anchor.offset(-origin[0], -origin[1]);
                            int top = getPaddingTop() + dp(16), bottom = getHeight() - getPaddingBottom() - dp(16);
                            int below = Math.max(0, bottom - (int) anchor.bottom - dp(16));
                            int above = Math.max(0, (int) anchor.top - dp(16) - top);
                            boolean after = below >= above;
                            int available = Math.max(above, below);
                            boolean compact = available < dp(144);
                            if (compact) available = Math.max(dp(96), (bottom - top) / 2);
                            int width = Math.min(getWidth() - dp(32) - getPaddingLeft() - getPaddingRight(), dp(480));
                            page.measure(MeasureSpec.makeMeasureSpec(Math.max(1, width), MeasureSpec.EXACTLY),
                                    MeasureSpec.makeMeasureSpec(Math.max(1, available), MeasureSpec.AT_MOST));
                            int x = Math.max(getPaddingLeft() + dp(16), Math.min(getWidth() - getPaddingRight() - dp(16) - width,
                                    (int) anchor.centerX() - width / 2));
                            int y = compact ? bottom - page.getMeasuredHeight()
                                    : after ? (int) anchor.bottom + dp(16) : (int) anchor.top - dp(16) - page.getMeasuredHeight();
                            y = Math.max(top, Math.min(bottom - page.getMeasuredHeight(), y));
                            page.layout(x, y, x + page.getMeasuredWidth(), y + page.getMeasuredHeight());
                        }
                    };
                    overlay.setOnApplyWindowInsetsListener((v, insets) -> {
                        v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                        return insets;
                    });
                    backdrop.setOnClickListener(v -> cancel());
                    backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                    overlay.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
                    overlay.addView(page, new FrameLayout.LayoutParams(-1, -2));
                    setContentView(overlay);
                    if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                        page.setAlpha(0); page.setTranslationY(dp(8));
                        page.animate().alpha(1).translationY(0).setDuration(160).start();
                    }
                }
                Window window = getWindow();
                if (window != null) {
                    window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    window.setLayout(Math.min(context.getResources().getDisplayMetrics().widthPixels - dp(32), dp(560)), -2);
                    window.setDimAmount(.52f);
                    if (backdrop != null) {
                        window.setLayout(-1, -1); window.setDimAmount(0); window.setWindowAnimations(0);
                        window.getDecorView().setSystemUiVisibility(theme.light()
                                ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
                    }
                    EditText input = firstInput(custom);
                    if (input != null) {
                        // AlertDialog's empty stock content marks the window as unsuitable for the IME.
                        window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
                        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
                        input.requestFocus();
                        input.post(() -> ((android.view.inputmethod.InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE))
                                .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT));
                    } else window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                }
            }
        };
    }
    private EditText firstInput(View view) {
        if (view instanceof EditText input) return input;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            EditText input = firstInput(group.getChildAt(i));
            if (input != null) return input;
        }
        return null;
    }
    private int dp(int value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }
    private void styleItem(Button item, boolean selected, String icon) {
        item.setSelected(selected);
        item.setTextColor(selected ? theme.onSelection()
                : isDestructive(item.getText().toString()) ? theme.error() : theme.ink());
        item.setBackground(theme.tonalFeedback(shape(selected ? theme.selection() : Color.TRANSPARENT, 0),
                context.getResources().getDisplayMetrics().density));
        ReaderIcon leading = icon == null ? null : new ReaderIcon(context, icon, item.getCurrentTextColor());
        if (leading != null) leading.setBounds(0, 0, dp(24), dp(24));
        if (selectedItem >= 0 || checked != null) {
            boolean radio = checked == null;
            int color = selected ? theme.accent() : theme.muted();
            GradientDrawable outline = shape(Color.TRANSPARENT, radio ? 10 : 4);
            outline.setStroke(dp(2), color);
            Drawable mark = radio ? shape(color, 5) : new ReaderIcon(context, "check", color);
            if (!selected) mark.setAlpha(0);
            LayerDrawable indicator = new LayerDrawable(new Drawable[]{outline, mark});
            indicator.setLayerSize(0, dp(20), dp(20));
            indicator.setLayerSize(1, dp(radio ? 10 : 16), dp(radio ? 10 : 16));
            indicator.setLayerGravity(0, Gravity.CENTER);
            indicator.setLayerGravity(1, Gravity.CENTER);
            indicator.setBounds(0, 0, dp(24), dp(24));
            item.setCompoundDrawablesRelative(leading == null ? indicator : leading, null,
                    leading == null ? null : indicator, null);
        } else if (leading != null) item.setCompoundDrawablesRelative(leading, null, null, null);
    }
    private boolean dismissLabel(String label) {
        return label.equals(context.getString(android.R.string.cancel)) || switch (label) {
            case "Отмена", "Закрыть", "Готово", "Cancel", "Close", "Done" -> true;
            default -> false;
        };
    }
    private LinearLayout column() { LinearLayout view = new LinearLayout(context); view.setOrientation(LinearLayout.VERTICAL); return view; }
    private TextView text(String value, int size) {
        TextView view = new TextView(context); view.setText(value); view.setTextSize(size); view.setTextColor(theme.ink()); view.setLineSpacing(dp(3), 1); return view;
    }
    private void gap(LinearLayout parent, int size) { parent.addView(new View(context), new LinearLayout.LayoutParams(1, dp(size))); }
    private GradientDrawable shape(int color, int radius) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d; }
    private boolean isDestructive(String label) {
        return switch (label) {
            case "Delete", "Удалить", "Delete permanently", "Удалить навсегда", "Remove download", "Убрать загрузку" -> true;
            default -> false;
        };
    }
    private Button control(String label) {
        Button button = new Button(context);
        button.setText(label); button.setTextSize(16); button.setAllCaps(false);
        int foreground = isDestructive(label) ? theme.error() : theme.ink();
        ReaderIcon icon = ReaderIcon.forLabel(context, label, foreground);
        if (icon != null) {
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        }
        button.setCompoundDrawablePadding(dp(12));
        button.setTextColor(foreground);
        button.setPadding(dp(16), dp(12), dp(16), dp(12));
        button.setMinHeight(dp(48)); button.setMinWidth(dp(48)); button.setMinimumWidth(dp(48));
        button.setStateListAnimator(null); button.setElevation(0);
        return button;
    }
}
