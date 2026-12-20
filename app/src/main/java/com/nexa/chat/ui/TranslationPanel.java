package com.nexa.chat.ui;

import android.view.View;
import android.widget.*;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.nexa.chat.R;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** One instance per live timeline. No persistent message or result cache. */
final class TranslationPanel {
    private final MessageColumn column;
    private final TranslationEngine engine;
    private final Map<View,Future<?>> jobs = new IdentityHashMap<>();
    private final Map<TextView,Runnable> lazy = new IdentityHashMap<>();
    private final Map<TextView,TextView> notes = new IdentityHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private BottomSheetDialog sheet;
    private boolean auto, wifi = true;
    private int target;
    private long generation;
    private final android.view.ViewTreeObserver.OnScrollChangedListener scroll = this::visible;

    TranslationPanel(MessageColumn view, TranslationEngine device) {
        column = view;
        engine = device;
        target = Languages.index(view.getResources().getConfiguration().getLocales().get(0).toLanguageTag());
        if (target == 2) target = 0;
    }

    void attach() { column.getViewTreeObserver().addOnScrollChangedListener(scroll); }
    void close() {
        reset();
        column.getViewTreeObserver().removeOnScrollChangedListener(scroll);
        worker.shutdownNow();
    }
    void reset() {
        generation++;
        column.removeCallbacks(afterLayout);
        for (Future<?> job : jobs.values()) job.cancel(true);
        jobs.clear();
        lazy.clear();
        notes.clear();
        if (sheet != null) sheet.dismiss();
    }

    private boolean visibleRow(View bubble) {
        android.graphics.Rect rect = new android.graphics.Rect();
        return bubble.isShown() && bubble.getGlobalVisibleRect(rect) && rect.height() > 0;
    }

    void visible() {
        if (!auto || !column.hasWindowFocus() || !column.isShown() || worker.isShutdown()) return;
        for (var bubble : new ArrayList<>(lazy.keySet())) {
            if (visibleRow(bubble))
                lazy.get(bubble).run();
        }
    }

    void unregister(TextView source) {
        lazy.remove(source);
        TextView note = notes.remove(source);
        if (note == null) return;
        Future<?> job = jobs.remove(note);
        if (job != null) job.cancel(true);
        note.setText("");
        column.removeView(note);
    }

    void register(TextView source, String text, BooleanSupplier allowed) {
        if (!TranslationEngine.eligible(text)) return;
        lazy.put(source, () -> {
            if (allowed.getAsBoolean() && !notes.containsKey(source)) translate(source,text,allowed);
        });
        if (auto) {
            column.removeCallbacks(afterLayout);
            column.post(afterLayout);
        }
    }

    private final Runnable afterLayout = this::visible;

    private boolean live(View source, BooleanSupplier allowed) {
        return source.isAttachedToWindow() && column.isAttachedToWindow()
                && source.isShown() && allowed.getAsBoolean() && !worker.isShutdown();
    }

    void translate(TextView source,String text, BooleanSupplier allowed) {
        if (!live(source,allowed) || !TranslationEngine.eligible(text)) return;
        TextView old = notes.get(source);
        if (old != null) {
            old.setVisibility(old.getVisibility()==View.VISIBLE ? View.GONE : View.VISIBLE);
            return;
        }
        TextView note = new TextView(source.getContext());
        note.setTextAppearance(R.style.NexaCaption);
        note.setPadding(16,8,16,16);
        note.setSaveEnabled(false);
        notes.put(source,note);
        column.addView(note,column.indexOfChild(source)+1);
        note.setOnClickListener(v -> note.setVisibility(View.GONE));
        run(note,text,() -> live(source,allowed),null);
    }

    private void run(TextView note,String text,BooleanSupplier allowed,Button use) {
        long ticket = generation;
        int language = target;
        boolean onlyWifi = wifi;
        if (jobs.containsKey(note) || worker.isShutdown()) return;
        note.setText(R.string.tr_identifying);
        jobs.put(note,worker.submit(() -> {
            String[] from = {""};
            String translated = null;
            int failure = R.string.tr_failed;
            try {
                translated = engine.translate(text,Languages.TAGS[language],onlyWifi,code -> {
                    from[0] = code;
                    note.post(() -> {
                        if (ticket == generation && jobs.containsKey(note) && live(note,allowed))
                            note.setText(R.string.tr_model);
                    });
                });
            } catch (InterruptedException retired) { return; }
            catch (IllegalArgumentException sameOrUnknown) { failure = R.string.tr_unknown; }
            catch (Exception unavailable) { /* never log input or translated text */ }
            String value = translated;
            int error = failure;
            column.post(() -> {
                if (ticket != generation || jobs.remove(note) == null) return;
                if (!live(note,allowed)) {
                    notes.values().remove(note);
                    note.setText(null);
                    if (note.getParent() == column) column.removeView(note);
                    return;
                }
                if (value == null) {
                    note.setText(error);
                    note.setOnClickListener(v -> {
                        if (live(note,allowed)) run(note,text,allowed,use);
                    });
                } else {
                    note.setText(Locale.forLanguageTag(from[0]).getDisplayLanguage(
                            note.getResources().getConfiguration().getLocales().get(0))
                            + " · Translated by Google\n" + value);
                    note.setOnClickListener(use == null ? v -> note.setVisibility(View.GONE) : null);
                    if (use != null) {
                        use.setEnabled(true);
                        use.setTag(value);
                    }
                }
            });
        }));
    }

    void settings(BooleanSupplier allowed, EditText draft) {
        if (!allowed.getAsBoolean() || worker.isShutdown()) return;
        if (sheet != null) sheet.dismiss();
        var ctx = column.getContext();
        var box = new BottomSheetDialog(ctx);
        sheet = box;
        var list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * ctx.getResources().getDisplayMetrics().density);
        list.setPadding(pad,pad,pad,pad);
        var header = new TextView(ctx);
        header.setTextAppearance(R.style.NexaSection);
        header.setText(R.string.tr_settings);
        list.addView(header);
        var picker = new Spinner(ctx);
        var names = new ArrayList<>(Arrays.asList(Languages.NAMES));
        names.remove(2);
        picker.setAdapter(new ArrayAdapter<>(ctx,android.R.layout.simple_spinner_dropdown_item,names));
        picker.setSelection(target>2?target-1:target);
        list.addView(picker,-1,3*pad);
        var wifiOnly = new CheckBox(ctx);
        wifiOnly.setText(R.string.tr_wifi);
        wifiOnly.setChecked(wifi);
        list.addView(wifiOnly);
        var automatic = new CheckBox(ctx);
        automatic.setText(R.string.tr_auto);
        automatic.setChecked(auto);
        list.addView(automatic);
        String baseline = draft == null ? "" : draft.getText().toString();
        var apply = new Button(ctx);
        apply.setText(draft == null ? android.R.string.ok : R.string.tr_preview);
        list.addView(apply);
        var preview = new TextView(ctx);
        preview.setSaveEnabled(false);
        list.addView(preview);
        var use = new Button(ctx);
        use.setText(R.string.tr_use);
        use.setEnabled(false);
        if (draft != null) list.addView(use);
        use.setOnClickListener(v -> {
            if (allowed.getAsBoolean() && draft.isEnabled() && baseline.contentEquals(draft.getText())
                    && use.getTag() instanceof String) {
                draft.setText((String)use.getTag());
                draft.setSelection(draft.length());
                box.dismiss();
            }
        });
        apply.setOnClickListener(v -> {
            if (!allowed.getAsBoolean()) { box.dismiss(); return; }
            int index = picker.getSelectedItemPosition();
            int next = index>=2 ? index+1 : index;
            if (target != next || auto != automatic.isChecked() || wifi != wifiOnly.isChecked()) {
                generation++;
                for (var f : jobs.values()) f.cancel(true);
                jobs.clear();
                for (var item : notes.values()) column.removeView(item);
                notes.clear();
            }
            target = next;
            wifi = wifiOnly.isChecked();
            auto = automatic.isChecked();
            if (draft == null) { box.dismiss(); return; }
            if (!TranslationEngine.eligible(baseline)) { preview.setText(R.string.tr_unknown); return; }
            apply.setEnabled(false);
            picker.setEnabled(false);
            automatic.setEnabled(false);
            wifiOnly.setEnabled(false);
            run(preview,baseline,() -> box.isShowing() && allowed.getAsBoolean()
                    && baseline.contentEquals(draft.getText()),use);
        });
        var models = new Button(ctx);
        models.setText(R.string.tr_models);
        list.addView(models);
        models.setOnClickListener(v -> {
            if (!allowed.getAsBoolean() || worker.isShutdown()) return;
            models.setEnabled(false);
            worker.execute(() -> {
                try {
                    var codes = engine.installed();
                    column.post(() -> {
                        if (!box.isShowing() || !allowed.getAsBoolean()) return;
                        if (codes.isEmpty()) models.setText(R.string.tr_empty);
                        for (String code : codes) {
                            var remove = new Button(ctx);
                            remove.setText(ctx.getString(R.string.tr_delete,code));
                            list.addView(remove);
                            remove.setOnClickListener(x -> {
                                if (!allowed.getAsBoolean() || worker.isShutdown()) return;
                                remove.setEnabled(false);
                                worker.execute(() -> {
                                    try { engine.delete(code); remove.post(() -> list.removeView(remove)); }
                                    catch(Exception ex) { remove.post(() -> remove.setEnabled(true)); }
                                });
                            });
                        }
                    });
                } catch(Exception failure) { models.post(() -> models.setEnabled(true)); }
            });
        });
        var scrollView = new ScrollView(ctx);
        scrollView.addView(list);
        box.setContentView(scrollView);
        box.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        box.setOnDismissListener(d -> {
            Future<?> pending = jobs.remove(preview);
            if (pending != null) pending.cancel(true);
            use.setTag(null);
            preview.setText(null);
            if (sheet == box) sheet = null;
            column.post(this::visible);
        });
        box.show();
    }
}
