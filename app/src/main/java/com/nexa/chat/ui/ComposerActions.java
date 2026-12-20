package com.nexa.chat.ui;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.nexa.chat.R;
import java.util.function.Consumer;

/** One conversation, one set of actions. The owner supplies only admitted operations. */
public final class ComposerActions {
    private final AppCompatActivity host;
    private final LinearLayout row, panel, grid;
    private final EditText input;
    private final ImageButton plus;
    private ImageButton camera, photo, voice;
    private Runnable location, files, video, image, record, shared;
    private ConversationCamera capture;
    private boolean open;
    private int width;

    public ComposerActions(AppCompatActivity host, LinearLayout row, EditText input, ImageButton plus) {
        this.host = host;
        this.row = row;
        this.input = input;
        this.plus = plus;
        panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        grid = new LinearLayout(host);
        grid.setOrientation(LinearLayout.VERTICAL);
        panel.addView(grid);
        panel.setVisibility(View.GONE);
        plus.setOnClickListener(v -> expanded(!open));
        row.post(this::fit);
        row.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (width != r-l || width == 0) {
                width = r-l;
                fit();
                if (open) tiles();
            }
        });
        input.setOnFocusChangeListener((v,focused) -> {
            if (focused) expanded(false);
            fit();
        });
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) {}
            public void onViewDetachedFromWindow(View v) {
                if (capture != null) capture.close();
            }
        });
    }

    public void media(Runnable file, Runnable movie, Runnable picture, Consumer<Uri> captured) {
        files = file;
        video = movie;
        image = picture;
        if (photo == null) photo = shortcut(R.drawable.nx_photo, R.string.inbox_photo, () -> image.run());
        if (captured != null && ConversationCamera.supported(host)) {
            capture = new ConversationCamera(host, captured);
            camera = ConversationScreen.icon(host,R.drawable.nx_camera,R.string.quick_camera);
            camera.setOnClickListener(v -> run(capture::take));
            row.addView(camera, row.indexOfChild(plus)+1);
        }
    }

    public void premium(Runnable locate, Runnable mic, Runnable gallery) {
        location = locate;
        record = mic;
        shared = gallery;
        if (record != null) voice = shortcut(R.drawable.nx_mic, R.string.media_record, record);
    }

    public void attach(LinearLayout container) {
        if (location == null && image == null && record == null && shared == null) {
            plus.setVisibility(View.GONE);
            return;
        }
        var scroll = new ScrollView(host) {
            @Override protected void onMeasure(int w, int h) {
                int cap = Math.max(dp(76),getResources().getDisplayMetrics().heightPixels / 4);
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(Math.min(cap,MeasureSpec.getSize(h)),MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(panel);
        container.addView(scroll, new LinearLayout.LayoutParams(-1,-2));
        fit();
    }

    private ImageButton shortcut(int drawable,int label,Runnable action) {
        var button = ConversationScreen.icon(host,drawable,label);
        button.setOnClickListener(v -> run(action));
        int index = row.indexOfChild(input);
        if (drawable == R.drawable.nx_photo && voice != null) index = row.indexOfChild(voice);
        row.addView(button,index);
        return button;
    }

    private int dp(int n) { return Math.round(n * host.getResources().getDisplayMetrics().density); }
    private void fit() {
        int available = width > 0 ? width : host.getResources().getDisplayMetrics().widthPixels;
        int reserve = dp(input.hasFocus() ? 182 : (host.getResources().getConfiguration().fontScale > 1.1f ? 152 : 106));
        int extra = Math.max(0,(available - row.getPaddingLeft() - row.getPaddingRight() - reserve) / dp(48) - 3);
        if (voice != null) voice.setVisibility(extra-- > 0 ? View.VISIBLE : View.GONE);
        if (photo != null) photo.setVisibility(extra-- > 0 ? View.VISIBLE : View.GONE);
        if (camera != null) camera.setVisibility(extra > 0 ? View.VISIBLE : View.GONE);
    }

    private void expanded(boolean show) {
        if (show) {
            input.clearFocus();
            var ime = host.getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (ime != null) ime.hideSoftInputFromWindow(input.getWindowToken(),0);
            tiles();
        }
        open = show;
        plus.setRotation(open ? 45 : 0);
        plus.setContentDescription(host.getText(open ? R.string.media_hide : R.string.messaging_media_add));
        panel.setVisibility(open ? View.VISIBLE : View.GONE);
    }

    private void run(Runnable action) {
        expanded(false);
        if (!plus.isEnabled() || !plus.isShown()) return;
        try { action.run(); }
        catch (android.content.ActivityNotFoundException | SecurityException denied) {
            Toast.makeText(host,R.string.media_unavailable,Toast.LENGTH_SHORT).show();
        }
    }

    private void tiles() {
        grid.removeAllViews();
        var config = host.getResources().getConfiguration();
        int columns = width < dp(336) || config.fontScale > 1.25f ? 2 : 4;
        add(columns, R.drawable.nx_location, R.string.media_place, location);
        add(columns, R.drawable.nx_pdf, R.string.media_files, files);
        add(columns, R.drawable.nx_video, R.string.inbox_video, video);
        add(columns, R.drawable.nx_photo, R.string.inbox_photo, image);
        if (camera != null && camera.getVisibility()!=View.VISIBLE)
            add(columns, R.drawable.nx_camera, R.string.quick_camera, capture::take);
        if (voice != null && voice.getVisibility()!=View.VISIBLE)
            add(columns, R.drawable.nx_mic, R.string.media_record, record);
        if (shared != null) {
            var link = new TextView(host);
            link.setGravity(Gravity.CENTER);
            link.setText(R.string.media_shared);
            link.setTextColor(host.getColor(R.color.home_accent));
            link.setMinHeight(dp(48));
            link.setOnClickListener(v -> run(shared));
            grid.addView(link,new LinearLayout.LayoutParams(-1,-2));
        }
    }

    private void add(int columns, int drawable, int label, Runnable action) {
        if (action == null) return;
        LinearLayout line = (LinearLayout)grid.getChildAt(grid.getChildCount()-1);
        if (line == null || line.getChildCount() == columns) {
            line = new LinearLayout(host);
            line.setGravity(Gravity.TOP);
            grid.addView(line,new LinearLayout.LayoutParams(-1,-2));
        }
        var item = new LinearLayout(host);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(dp(2),dp(6),dp(2),dp(4));
        item.setContentDescription(host.getText(label));
        item.setOnClickListener(v -> run(action));
        item.setFocusable(true);
        var icon = new ImageView(host);
        var circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor((host.getColor(R.color.home_accent) & 0x00ffffff) | 0x1b000000);
        icon.setBackground(circle);
        icon.setImageResource(drawable);
        icon.setImageTintList(ColorStateList.valueOf(host.getColor(R.color.home_accent)));
        icon.setPadding(dp(10),dp(10),dp(10),dp(10));
        item.addView(icon,new LinearLayout.LayoutParams(dp(44),dp(44)));
        var text = new TextView(host);
        text.setText(label);
        text.setTextSize(12);
        text.setGravity(Gravity.CENTER);
        text.setTextColor(host.getColor(R.color.home_text));
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(text);
        line.addView(item,new LinearLayout.LayoutParams(0,-2,1));
    }
}
