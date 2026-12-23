package com.nexa.chat.ui;

import android.view.*;
import android.widget.*;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.nexa.chat.R;

/** Activity-local destination. No retained views, saved message rows or extra session owner. */
public final class ConversationScreen {
    private final AppCompatActivity host;
    private final FrameLayout container;
    private final FrameLayout page;
    private final OnBackPressedCallback back;
    // INVISIBLE would trigger Inbox.onVisibilityAggregated(false) and retire its active reader.
    private final java.util.List<Runnable> uncover = new java.util.ArrayList<>();
    private android.app.Dialog emoji;
    private Runnable exit;
    private boolean mounted;
    private final ScrollView history;
    private final TextView name;
    private final int fallback;

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }

    public ConversationScreen(AppCompatActivity host, boolean group, String title,
                              ScrollView history, LinearLayout body, TextView status) {
        this.host = host;
        this.history = history;
        container = host.findViewById(android.R.id.content);

        this.group = group;
        page = new FrameLayout(host);
        var chat = new LinearLayout(host);
        chat.setOrientation(LinearLayout.VERTICAL);
        page.addView(chat,-1,-1);
        page.setSaveFromParentEnabled(false);
        page.setClickable(true);
        page.setFocusableInTouchMode(true);
        page.setBackgroundResource(R.color.home_surface);
        ViewCompat.setOnApplyWindowInsetsListener(page, (v, insets) -> {
            var safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            int gutter = Math.max(0, (v.getWidth() - dp(820)) / 2);
            v.setPadding(gutter + safe.left, safe.top, gutter + safe.right, safe.bottom);
            return insets;
        });
        page.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r-l != or-ol) v.requestApplyInsets();
        });
        var header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(6), dp(16), dp(6));
        var arrow = icon(host, R.drawable.nx_chat_back, androidx.appcompat.R.string.abc_action_bar_up_description);
        arrow.setOnClickListener(v -> dismiss());
        header.addView(arrow);
        var avatar = new ImageView(host);
        peerFace=avatar;
        avatar.setBackgroundResource(R.drawable.nx_circle);
        avatar.setImageResource(group ? R.drawable.ic_home_groups : R.drawable.ic_home_profile);
        avatar.setColorFilter(host.getColor(R.color.home_accent));
        avatar.setPadding(dp(8),dp(8),dp(8),dp(8));
        header.addView(avatar, dp(40), dp(40));
        var labels = new LinearLayout(host);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPaddingRelative(dp(12),0,0,0);
        name = new TextView(host);
        name.setTextSize(18);
        name.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
        name.setTextColor(host.getColor(R.color.home_text));
        name.setSingleLine();
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        fallback = group ? R.string.projection_group : R.string.projection_user;
        name.setText(title == null || title.trim().isEmpty() ? host.getString(fallback) : title);
        labels.addView(name);
        if (status != null) {
            status.setPadding(0,0,0,0);
            labels.addView(status);
        }
        count = new TextView(host);
        count.setTextAppearance(R.style.NexaCaption);
        count.setVisibility(View.GONE);
        labels.addView(count);
        header.setContentDescription(host.getText(R.string.chat_info));
        name.setOnClickListener(v -> details());
        header.setOnClickListener(v -> details());
        avatar.setOnClickListener(v -> details());
        labels.setOnClickListener(v -> details());
        header.addView(labels, new LinearLayout.LayoutParams(0,-2,1));
        callHeader = header;
        chat.addView(header);
        var divider = new View(host);
        divider.setBackgroundResource(R.color.nx_divider);
        chat.addView(divider,-1,dp(1));
        history.setBackgroundResource(R.color.home_background);
        history.setVerticalScrollBarEnabled(false);
        history.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (b-t < ob-ot && history.getChildAt(0).getHeight() <= history.getScrollY()+ob-ot+1)
                bottom();
        });
        var stage = new FrameLayout(host);
        body.removeView(history);
        stage.addView(history,-1,-1);
        var latest = icon(host,R.drawable.nx_chat_back,R.string.chat_latest);
        latest.setRotation(-90);
        latest.setBackgroundResource(R.drawable.nx_circle);
        latest.setVisibility(View.GONE);
        latest.setOnClickListener(v -> bottom());
        var floatParams = new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.BOTTOM|Gravity.END);
        floatParams.setMargins(dp(12),dp(12),dp(12),dp(12));
        stage.addView(latest,floatParams);
        history.setOnScrollChangeListener((v,x,y,ox,oy) -> latest.setVisibility(
                history.getChildAt(0).getHeight() - history.getHeight() - y > dp(48) ? View.VISIBLE : View.GONE));
        body.addView(stage,0,new LinearLayout.LayoutParams(-1,0,1));
        chat.addView(body, new LinearLayout.LayoutParams(-1,0,1));
        back = new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { pop(); }
        };
    }

    private final java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
    private final java.util.ArrayList<String> texts = new java.util.ArrayList<>();
    private final java.util.LinkedHashSet<String> links = new java.util.LinkedHashSet<>();
    private java.util.function.Consumer<LinearLayout> extra;
    private java.util.function.BooleanSupplier allowed;
    private final boolean group;
    private final TextView count;


    public void post(Runnable task) { host.runOnUiThread(() -> page.post(task)); }

    public void bind(java.util.function.BooleanSupplier allowed, java.util.function.Consumer<LinearLayout> extra) {
        this.allowed = allowed;
        this.extra = extra;
    }

    public boolean admitted() { return mounted && allowed != null && allowed.getAsBoolean(); }

    private void hideKeyboard() {
        host.getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(page.getWindowToken(), 0);
    }

    public void pop() {
        if (stack.isEmpty()) { dismiss(); return; }
        hideKeyboard();
        View old = stack.pop();
        page.removeView(old);
        for (int i = 0; i < page.getChildCount(); i++)
            page.getChildAt(i).setVisibility(stack.isEmpty() || page.getChildAt(i) == stack.peek()
                    ? View.VISIBLE : View.INVISIBLE);
        history.getChildAt(0).invalidate();
    }

    public void resetPages() {
        while (!stack.isEmpty()) pop();
        texts.clear();
        links.clear();
    }

    public void beginRows() { texts.clear(); links.clear(); }

    public void record(String body) {
        if (body == null || body.isEmpty()) return;
        texts.add(body);
        var match = android.util.Patterns.WEB_URL.matcher(body);
        while (match.find()) {
            String url = match.group();
            if (url.startsWith("https://") || url.startsWith("http://")) links.add(url);
        }
    }

    public void identity(String label, long members) {
        if (label != null && !label.trim().isEmpty()) name.setText(label);
        count.setText(host.getResources().getQuantityString(R.plurals.member_total, (int)Math.min(Integer.MAX_VALUE, members), members));
        count.setVisibility(View.VISIBLE);
    }

    public LinearLayout destination(int label, boolean scrolling) {
        var root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.color.home_background);
        root.setClickable(true);
        root.setFocusableInTouchMode(true);
        root.setSaveFromParentEnabled(false);
        var bar = new LinearLayout(host);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.color.home_surface);
        var up = icon(host, R.drawable.nx_chat_back, androidx.appcompat.R.string.abc_action_bar_up_description);
        up.setOnClickListener(v -> pop());
        bar.addView(up);
        var caption = new TextView(host);
        caption.setText(label);
        caption.setTextSize(18);
        caption.setTextColor(host.getColor(R.color.home_text));
        bar.addView(caption);
        root.addView(bar);
        var list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        if (scrolling) {
            var viewport = new ScrollView(host);
            list.setPadding(dp(16),dp(16),dp(16),dp(24));
            viewport.addView(list);
            root.addView(viewport, new LinearLayout.LayoutParams(-1,0,1));
        } else root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        hideKeyboard();
        for (int i = 0; i < page.getChildCount(); i++) page.getChildAt(i).setVisibility(View.INVISIBLE);
        stack.push(root);
        page.addView(root,new FrameLayout.LayoutParams(-1,-1));
        root.requestFocus();
        return list;
    }

    public TextView line(LinearLayout list, CharSequence label, Runnable tap) {
        TextView row = new TextView(host);
        row.setText(label);
        row.setTextSize(tap == null ? 14 : 16);
        row.setPadding(dp(14),dp(12),dp(14),dp(12));
        row.setTextColor(host.getColor(tap == null ? R.color.home_secondary : R.color.home_text));
        if (tap != null) {
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinHeight(dp(50));
            row.setBackgroundResource(R.drawable.nx_row);
            row.setOnClickListener(v -> { if (admitted() && v.isShown()) tap.run(); });
        }
        var lp = new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin = dp(5);
        list.addView(row,lp);
        return row;
    }

    public void hero(LinearLayout list, CharSequence title, boolean isGroup) {
        var face = new ImageView(host);
        face.setImageResource(isGroup ? R.drawable.ic_home_groups : R.drawable.ic_home_profile);
        face.setPadding(dp(21),dp(21),dp(21),dp(21));
        face.setBackgroundResource(R.drawable.nx_circle);
        var lp = new LinearLayout.LayoutParams(dp(88),dp(88));
        lp.gravity = Gravity.CENTER;
        if(!isGroup && !group){detailFace=face;applyPhoto(face,dp(21));}
        list.addView(face,lp);
        var label = line(list,title,null);
        label.setTextColor(host.getColor(R.color.home_text));
        label.setTextSize(22);
        label.setGravity(Gravity.CENTER);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }

    private Runnable gallery;
    public void gallery(Runnable open) { gallery = open; }

    private TranslationPanel translations;
    private EditText translationDraft;
    private java.util.function.BooleanSupplier canTranslate;
    public void translationTools(MessageColumn timeline, EditText input,
                                 java.util.function.BooleanSupplier permitted) {
        translations = timeline.translations;
        translationDraft = input;
        canTranslate = () -> mounted && permitted.getAsBoolean();
    }

    private void details() {
        if (!admitted() || !stack.isEmpty()) return;
        var list = destination(R.string.chat_info,true);
        hero(list,name.getText(),group);
        if (count.getVisibility() == View.VISIBLE) line(list,count.getText(),null).setGravity(Gravity.CENTER);
        line(list,host.getText(R.string.chat_scope),null);
        line(list,host.getText(R.string.chat_find),this::search);
        if (!links.isEmpty()) line(list,host.getText(R.string.chat_links),() -> {
            var urls = destination(R.string.chat_links,true);
            for (var link : links) line(urls,link,null);
        });
        if (translations != null && canTranslate.getAsBoolean()) {
            line(list,host.getText(R.string.tr_settings),() -> translations.settings(canTranslate,null));
            if (translationDraft.isEnabled() && translationDraft.length() > 0)
                line(list,host.getText(R.string.tr_preview),() -> translations.settings(canTranslate,translationDraft));
        }
        if (gallery != null) line(list,host.getText(R.string.chat_media),gallery);
        if (extra != null) extra.accept(list);
    }

    private void search() {
        var list = destination(R.string.chat_find,true);
        var query = new EditText(host);
        query.setSingleLine();
        query.setHint(R.string.chat_find);
        query.setBackgroundResource(R.drawable.nx_entry);
        query.setPadding(dp(14),dp(12),dp(14),dp(12));
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        list.addView(query);
        var results = new LinearLayout(host);
        results.setOrientation(LinearLayout.VERTICAL);
        list.addView(results);
        query.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a,int b,int c) {}
            public void onTextChanged(CharSequence s,int a,int b,int c) {}
            public void afterTextChanged(android.text.Editable s) {
                results.removeAllViews();
                if (!admitted() || s.length() == 0) return;
                String term = s.toString().toLowerCase(java.util.Locale.ROOT);
                for (String body : texts) if (body.toLowerCase(java.util.Locale.ROOT).contains(term))
                    line(results,body,null);
                if (results.getChildCount() == 0) line(results,host.getText(R.string.chat_empty),null);
            }
        });
    }
    public void addEmoji(LinearLayout row, EditText input) {
        var trigger = icon(host, R.drawable.nx_smile, R.string.nx_chat_emoji);
        row.addView(trigger, row.indexOfChild(input) + 1);
        trigger.setOnClickListener(v -> {
            if (!mounted || !input.isEnabled() || emoji != null) return;
            var sheet = new com.google.android.material.bottomsheet.BottomSheetDialog(host);
            emoji = sheet;
            var grid = new GridLayout(host);
            grid.setColumnCount(5);
            grid.setPadding(0,dp(16),0,dp(24));
            if (translations != null && canTranslate.getAsBoolean()) {
                var translate = icon(host,R.drawable.nx_nav_language,R.string.tr_preview);
                translate.setOnClickListener(t -> {
                    sheet.dismiss();
                    if (input.isEnabled() && canTranslate.getAsBoolean())
                        translations.settings(canTranslate,input);
                });
                grid.addView(translate);
            }
            for (String symbol : new String[]{"😀","😄","🥰","😂","😅","😎","😮","🥳","👍","👏","🙏","❤️","🔥","🎉","✨"}) {
                var item = new TextView(host);
                item.setText(symbol);
                item.setTextSize(24);
                item.setGravity(Gravity.CENTER);
                item.setMinHeight(dp(54));
                item.setOnClickListener(t -> {
                    if (mounted && emoji == sheet && input.isEnabled() && input.isShown()) {
                        int a = Math.max(0,input.getSelectionStart());
                        int b = Math.max(0,input.getSelectionEnd());
                        input.getText().replace(Math.min(a,b),Math.max(a,b),symbol);
                    }
                    sheet.dismiss();
                });
                var params = new GridLayout.LayoutParams();
                params.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                params.width = 0;
                grid.addView(item,params);
            }
            sheet.setContentView(grid);
            sheet.setOnDismissListener(d -> emoji = null);
            sheet.show();
        });
    }

    private ImageView peerFace, detailFace;
    private android.graphics.Bitmap peerBitmap;
    void applyPhoto(ImageView view, int inset) {
        if(view==null)return;
        if(peerBitmap==null){
            view.setPadding(inset,inset,inset,inset);
            view.setImageResource(R.drawable.ic_home_profile);
            view.setColorFilter(host.getColor(R.color.home_accent));
        } else {
            view.clearColorFilter();
            view.setPadding(0,0,0,0);
            var photo=androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(host.getResources(),peerBitmap);
            photo.setCircular(true);
            view.setImageDrawable(photo);
        }
    }
    public void peerTitle(String title){
        if(!group && title!=null && !title.trim().isEmpty())name.setText(title);
    }
    public void peerImage(android.graphics.Bitmap bitmap){
        if(group)return;
        peerBitmap=bitmap;
        applyPhoto(peerFace,dp(8));
        applyPhoto(detailFace,dp(21));
        if(calls!=null) calls.peerImage(bitmap);
    }
    private LinearLayout callHeader;
    private CallPanel calls;

    /** Rebind only to the current conversation owner. */
    public void bindCalls(CallPanel.Port port) {
        if (calls != null) calls.close();
        calls = port == null || !isShowing() ? null : new CallPanel(host, callHeader, port, group);
    }

    public void clearTitle() {
        bindCalls(null);
        if (emoji != null) emoji.dismiss();
        resetPages();
        count.setVisibility(View.GONE);
        name.setText(fallback);
    }
    public boolean isShowing() { return mounted; }
    public void setExit(Runnable action) { exit = action; }

    public void show() {
        mounted = true;
        for (int i = 0; i < container.getChildCount(); i++) {
            var child = container.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE) {
                int importance = child.getImportantForAccessibility();
                float alpha = child.getAlpha();
                child.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                child.setAlpha(0f);
                uncover.add(() -> {
                    child.setAlpha(alpha);
                    child.setImportantForAccessibility(importance);
                });
            }
        }
        container.addView(page, new FrameLayout.LayoutParams(-1,-1));
        page.requestFocus();
        page.requestApplyInsets();
        host.getOnBackPressedDispatcher().addCallback(back);
        page.setAlpha(0f);
        page.animate().alpha(1f).setDuration(140).withEndAction(() -> history.getChildAt(0).invalidate());
    }

    public void bottom() {
        history.post(() -> {
            if (mounted) history.scrollTo(0, history.getChildAt(0).getHeight());
        });
    }

    public void dismiss() {
        peerImage(null);
        bindCalls(null);
        if (!mounted) return;
        mounted = false;
        resetPages();
        back.remove();
        page.animate().cancel();
        host.getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(page.getWindowToken(),0);
        container.removeView(page);
        if (emoji != null) emoji.dismiss();
        for (Runnable restore : uncover) restore.run();
        uncover.clear();
        Runnable action = exit;
        exit = null;
        if (action != null) action.run();
    }

    public static ImageButton icon(AppCompatActivity host, int image, int label) {
        var button = new ImageButton(host);
        int side = Math.round(48 * host.getResources().getDisplayMetrics().density);
        button.setLayoutParams(new LinearLayout.LayoutParams(side,side));
        button.setImageResource(image);
        button.setColorFilter(host.getColor(R.color.home_accent));
        button.setContentDescription(host.getText(label));
        var attr = new android.util.TypedValue();
        host.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,attr,true);
        button.setBackgroundResource(attr.resourceId);
        return button;
    }

    public static void sendIcon(AppCompatActivity host, Button button, int label) {
        int side = Math.round(48 * host.getResources().getDisplayMetrics().density);
        button.setLayoutParams(new LinearLayout.LayoutParams(side,side));
        button.setBackgroundResource(R.drawable.nx_chat_send);
        button.setBackgroundTintList(null);
        button.setContentDescription(host.getText(label));
        button.setText(null);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setPadding(0,0,0,0);
        button.setCompoundDrawables(null,null,null,null);
    }
}
